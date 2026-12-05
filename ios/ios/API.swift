import Foundation
import Security

struct Tokens: Codable { let accessToken: String; let refreshToken: String }
struct Account: Codable { let id: UUID; let email: String }
struct LoginSession: Decodable, Identifiable {
    let id: UUID
    let channel: String
    let createdAt: String
    let lastUsedAt: String
    let expiresAt: String
    let revoked: Bool
}
struct Empty: Decodable {}
struct APIError: LocalizedError {
    let status: Int
    let code: String?
    var errorDescription: String? {
        if code == "MAIL_NOT_CONFIGURED" { return "서버에 인증 메일 발송이 설정되어 있지 않습니다." }
        if code == "HTTPS_REQUIRED" { return "HTTPS를 지원하는 Life Diary 서버 주소를 확인하세요." }
        return switch status {
        case 400: "입력 내용이나 요청 대상의 상태를 확인하세요."
        case 401: "로그인 정보 또는 인증 토큰을 확인하세요."
        case 403: "이 요청을 실행할 권한이 없습니다."
        case 404: "기록 또는 서버 기능을 찾을 수 없습니다."
        case 409: "기록이 변경되었습니다. 새로고침한 뒤 다시 시도하세요."
        case 429: "요청이 너무 많습니다. 잠시 후 다시 시도하세요."
        case 500...599: "서버에서 처리하지 못했습니다. 서버와 로컬 AI 상태를 확인하세요. (\(status))"
        default: "요청을 처리하지 못했습니다. (\(status))"
        }
    }
}

private final class NoRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                    completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

struct ExpiredSession: LocalizedError {
    var errorDescription: String? { "로그인 세션이 만료되었습니다. 다시 로그인하세요." }
}

@MainActor final class API {
    private var accessToken: String?
    private var refreshToken: String?
    private var refresh: Task<Tokens, Error>?
    private let session: URLSession
    private let keychainService: String
    let origin: URL

    init(origin: URL, keychainService: String = "com.lifediary.ios.auth") {
        self.origin = origin
        self.keychainService = keychainService
        let config = URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies = false
        config.urlCache = nil
        config.timeoutIntervalForRequest = 160
        config.timeoutIntervalForResource = 180
        session = URLSession(configuration: config, delegate: NoRedirect(), delegateQueue: nil)
    }

    deinit { session.finishTasksAndInvalidate() }

    static func address(_ text: String, account: Bool) throws -> URL {
        guard let parts = URLComponents(string: text.trimmed), let url = parts.url,
              let host = parts.host, !host.isEmpty, parts.user == nil, parts.password == nil,
              parts.query == nil, parts.fragment == nil, parts.path.isEmpty || parts.path == "/",
              let scheme = parts.scheme?.lowercased(),
              scheme == "https" || (!account && scheme == "http" && ["localhost", "127.0.0.1", "::1", "[::1]"].contains(host.lowercased()))
        else { throw AppError(account ? "계정 서버의 HTTPS 주소를 입력하세요." : "HTTPS 주소 또는 이 기기의 HTTP 루프백 주소를 입력하세요.") }
        var normalized = parts
        normalized.path = ""
        normalized.scheme = scheme
        normalized.host = host.lowercased()
        if (scheme == "https" && normalized.port == 443) || (scheme == "http" && normalized.port == 80) {
            normalized.port = nil
        }
        return normalized.url ?? url
    }

    private var key: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: keychainService,
         kSecAttrAccount as String: origin.absoluteString]
    }

    func restore() throws -> Bool {
        var request = key
        request[kSecReturnData as String] = true
        var result: CFTypeRef?
        let status = SecItemCopyMatching(request as CFDictionary, &result)
        if status == errSecItemNotFound { return false }
        guard status == errSecSuccess, let data = result as? Data else { throw AppError("키체인에서 로그인 정보를 읽지 못했습니다.") }
        guard let token = String(data: data, encoding: .utf8), !token.isEmpty else { throw AppError("저장된 인증 정보가 올바르지 않습니다.") }
        refreshToken = token
        return true
    }

    func store(_ value: Tokens) throws {
        let data = Data(value.refreshToken.utf8)
        let fields: [String: Any] = [kSecValueData as String: data,
                                     kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly]
        var status = SecItemUpdate(key as CFDictionary, fields as CFDictionary)
        if status == errSecItemNotFound {
            status = SecItemAdd(key.merging(fields) { _, new in new } as CFDictionary, nil)
        }
        guard status == errSecSuccess else { throw AppError("로그인 정보를 키체인에 저장하지 못했습니다.") }
        accessToken = value.accessToken
        refreshToken = value.refreshToken
    }

    func clear() throws {
        refresh?.cancel()
        refresh = nil
        accessToken = nil
        refreshToken = nil
        let status = SecItemDelete(key as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else { throw AppError("키체인에서 로그인 정보를 지우지 못했습니다.") }
    }

    func get<T: Decodable>(_ path: String, signed: Bool = true, query: [URLQueryItem] = [], installation: UUID? = nil,
                           expectedAccount: UUID? = nil) async throws -> T {
        if let installation {
            return try await fetch(path, method: "GET", body: nil, access: nil, query: query, installation: installation)
        }
        return try await request(path, method: "GET", body: nil, signed: signed, query: query, expectedAccount: expectedAccount)
    }

    func send<T: Decodable>(_ path: String, _ method: String = "POST", _ payload: some Encodable,
                            signed: Bool = true, expectedAccount: UUID? = nil) async throws -> T {
        try await request(path, method: method, body: JSONEncoder().encode(payload), signed: signed, expectedAccount: expectedAccount)
    }

    func send<T: Decodable>(_ path: String, _ payload: some Encodable, signed: Bool = true) async throws -> T {
        try await send(path, "POST", payload, signed: signed)
    }

    func act(_ path: String, _ method: String) async throws {
        let _: Empty = try await request(path, method: method, body: nil, signed: true)
    }

    private func request<T: Decodable>(_ path: String, method: String, body: Data?, signed: Bool,
                                       query: [URLQueryItem] = [], expectedAccount: UUID? = nil) async throws -> T {
        if signed && accessToken == nil { try await renew() }
        let access = signed ? accessToken : nil
        do { return try await fetch(path, method: method, body: body, access: access, query: query, expectedAccount: expectedAccount) }
        catch let error as APIError where error.status == 401 && error.code != "SESSION_CHANGED" && signed {
            if accessToken == access { try await renew() }
            return try await fetch(path, method: method, body: body, access: accessToken, query: query, expectedAccount: expectedAccount)
        }
    }

    private func renew() async throws {
        if let refresh { _ = try await refresh.value; return }
        guard let refreshToken else { throw ExpiredSession() }
        let task = Task {
            let body = try JSONEncoder().encode(["token": refreshToken])
            let value: Tokens
            do { value = try await fetch("api/v2/auth/mobile/refresh", method: "POST", body: body, access: nil, query: []) }
            catch let error as APIError where error.status == 401 { throw ExpiredSession() }
            try Task.checkCancellation()
            try store(value)
            return value
        }
        refresh = task
        defer { refresh = nil }
        _ = try await task.value
    }

    private func fetch<T: Decodable>(_ path: String, method: String, body: Data?, access: String?,
                                     query: [URLQueryItem], installation: UUID? = nil, expectedAccount: UUID? = nil) async throws -> T {
        var url = URLComponents(url: origin.appending(path: path), resolvingAgainstBaseURL: false)!
        if !query.isEmpty { url.queryItems = query }
        var request = URLRequest(url: url.url!)
        request.httpMethod = method
        request.httpBody = body
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if body != nil { request.setValue("application/json", forHTTPHeaderField: "Content-Type") }
        if let installation { request.setValue(installation.uuidString, forHTTPHeaderField: "X-Client-Id") }
        if let expectedAccount { request.setValue(expectedAccount.uuidString.lowercased(), forHTTPHeaderField: "X-Expected-Account") }
        if let access { request.setValue("Bearer \(access)", forHTTPHeaderField: "Authorization") }
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw AppError("서버 응답을 확인할 수 없습니다.") }
        guard (200..<300).contains(http.statusCode) else {
            let error = try? JSONDecoder().decode([String: String].self, from: data)
            throw APIError(status: http.statusCode, code: error?["code"])
        }
        if let empty = Empty() as? T { return empty }
        do { return try JSONDecoder().decode(T.self, from: data) }
        catch { throw AppError("서버 응답 형식을 읽을 수 없습니다.") }
    }
}
