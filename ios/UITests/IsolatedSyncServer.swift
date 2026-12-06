import Foundation
import Network
import XCTest

/// The runner talks directly to the isolated server as a second client.
struct IsolatedSyncServer {
    let origin: URL
    private let controlKey: String

    init() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let address = env["LIFEDIARY_QA_ORIGIN"], let key = env["LIFEDIARY_QA_CONTROL"] else {
            throw XCTSkip("Requires the loopback IsolatedDomainServer and its synthetic mailbox.")
        }
        let url = try XCTUnwrap(URL(string: address))
        guard url.scheme == "https", ["localhost", "127.0.0.1"].contains(url.host),
              url.port != nil, url.user == nil, url.password == nil, url.query == nil,
              url.fragment == nil, url.path.isEmpty || url.path == "/" else {
            throw QAError("Expected an isolated loopback HTTPS origin.")
        }
        origin = url
        controlKey = key
        let status = try await request("/__qa/status", control: true)
        _ = try XCTUnwrap(status["instance"] as? String)
    }

    struct User {
        let email = "ios-" + UUID().uuidString.prefix(12).lowercased() + "@example.test"
        let password = "Calendar-QA-" + UUID().uuidString.prefix(12)
        var credentials: [String: String] { ["email": email, "password": password] }
    }

    func request(_ path: String, body: [String: Any]? = nil, bearer: String? = nil,
                 control: Bool = false, status: Int? = nil) async throws -> [String: Any] {
        let url = try XCTUnwrap(URL(string: origin.absoluteString.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + path))
        var request = URLRequest(url: url)
        request.timeoutInterval = 8
        if let body {
            request.httpMethod = "POST"
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        if control { request.setValue(controlKey, forHTTPHeaderField: "X-QA-Control") }
        if let bearer { request.setValue("Bearer " + bearer, forHTTPHeaderField: "Authorization") }
        let (data, response) = try await URLSession.shared.data(for: request)
        let code = try XCTUnwrap((response as? HTTPURLResponse)?.statusCode)
        guard status.map({ code == $0 }) ?? (200..<300).contains(code) else {
            throw QAError("\(request.httpMethod ?? "GET") \(url.path) returned \(code)")
        }
        return data.isEmpty ? [:] : try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    func verifyToken(_ user: User) async throws -> String {
        let mail = try await request("/__qa/mail?purpose=VERIFY&email=" + user.email, control: true)
        return try XCTUnwrap(mail["token"] as? String)
    }

    func register(_ user: User) async throws {
        _ = try await request("/api/v2/auth/register", body: user.credentials)
        let token = try await verifyToken(user)
        _ = try await request("/api/v2/auth/verify", body: ["token": token])
    }

    func login(_ user: User) async throws -> String {
        let response = try await request("/api/v2/auth/mobile/login", body: user.credentials)
        return try XCTUnwrap(response["accessToken"] as? String)
    }

    func rows(_ token: String) async throws -> [[String: Any]] {
        let response = try await request("/api/v2/sync/pull?cursor=0", bearer: token)
        return try XCTUnwrap(response["records"] as? [[String: Any]])
    }

    func waitForRow(_ token: String, matching: ([String: Any]) -> Bool) async throws -> [String: Any] {
        for _ in 0..<40 {
            if let row = try await rows(token).first(where: matching) { return row }
            try await Task.sleep(nanoseconds: 250_000_000)
        }
        throw QAError("The expected server record did not arrive.")
    }

    func change(_ row: [String: Any], title: String?, token: String) async throws -> [String: Any] {
        var payload = try XCTUnwrap(row["payload"] as? [String: Any])
        if let title { payload["title"] = title }
        let operation: [String: Any] = [
            "action": title == nil ? "DELETE" : "UPDATE", "entityType": "SCHEDULE",
            "entityId": try XCTUnwrap(row["id"]), "baseRevision": try XCTUnwrap(row["revision"]),
            "operationId": UUID().uuidString.lowercased(), "payload": title == nil ? NSNull() as Any : payload
        ]
        let response = try await request("/api/v2/sync/push", body: operation, bearer: token)
        return try XCTUnwrap(response["record"] as? [String: Any])
    }
}

struct QAError: LocalizedError {
    let errorDescription: String?
    init(_ message: String) { errorDescription = message }
}

/// Drops actual TCP connections for the app while the independent peer keeps using the server.
/// TLS bytes pass through unchanged, and the listener is bound to loopback.
final class LoopbackRelay {
    private let queue = DispatchQueue(label: "LifeDiary.QA.relay")
    private let listener: NWListener
    private let upstream: NWEndpoint.Port
    private var online = true
    private var pairs: [UUID: (NWConnection, NWConnection)] = [:]

    init(upstreamPort: Int) throws {
        upstream = try XCTUnwrap(NWEndpoint.Port(rawValue: UInt16(upstreamPort)))
        let tcp = NWParameters.tcp
        tcp.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        listener = try NWListener(using: tcp)
    }

    func start() async throws -> URL {
        listener.newConnectionHandler = { [weak self] connection in self?.accept(connection) }
        return try await withCheckedThrowingContinuation { continuation in
            listener.stateUpdateHandler = { [weak self] state in
                guard let self else { return }
                switch state {
                case .ready:
                    self.listener.stateUpdateHandler = nil
                    if let port = self.listener.port, let url = URL(string: "https://127.0.0.1:\(port.rawValue)") {
                        continuation.resume(returning: url)
                    } else { continuation.resume(throwing: QAError("No relay port")) }
                case .failed(let error):
                    self.listener.stateUpdateHandler = nil
                    continuation.resume(throwing: error)
                default: break
                }
            }
            listener.start(queue: queue)
        }
    }

    func setOnline(_ enabled: Bool) {
        queue.sync {
            online = enabled
            if !enabled {
                for (_, pair) in pairs { pair.0.cancel(); pair.1.cancel() }
                pairs.removeAll()
            }
        }
    }

    func stop() {
        setOnline(false)
        listener.cancel()
    }

    private func accept(_ client: NWConnection) {
        guard online else { client.cancel(); return }
        let server = NWConnection(host: "127.0.0.1", port: upstream, using: .tcp)
        let id = UUID()
        pairs[id] = (client, server)
        let finish = { [weak self] in
            if let pair = self?.pairs.removeValue(forKey: id) { pair.0.cancel(); pair.1.cancel() }
        }
        client.start(queue: queue)
        server.start(queue: queue)
        forward(client, to: server, finish: finish)
        forward(server, to: client, finish: finish)
    }

    private func forward(_ source: NWConnection, to target: NWConnection, finish: @escaping () -> Void) {
        source.receive(minimumIncompleteLength: 1, maximumLength: 65536) { [weak self] data, _, ended, error in
            guard error == nil, let data, !data.isEmpty else { finish(); return }
            target.send(content: data, completion: .contentProcessed { error in
                if error != nil || ended { finish() } else { self?.forward(source, to: target, finish: finish) }
            })
        }
    }
}

@MainActor
func dismissPasswordPrompt(in app: XCUIApplication, signup: Bool) {
    // Password AutoFill contributes its sheet to the application's accessibility tree.
    let labels = signup ? ["닫기", "Close"] : ["지금 안 함", "Not Now"]
    let button = app.buttons.matching(NSPredicate(format: "label IN %@", labels)).firstMatch
    if button.waitForExistence(timeout: 3), button.isHittable { button.tap() }
}
