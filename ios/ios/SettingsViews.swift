import SwiftUI

struct SettingsView: View {
    @EnvironmentObject private var model: DiaryModel
    @Environment(\.openURL) private var openURL
    @State private var server = false
    @State private var legacy = false
    @State private var logoutAll = false
    @State private var logoutLocal = false

    var body: some View {
        Form {
            Section("저장 및 계정") {
                if let account = model.account {
                    LabeledContent("이메일", value: account.email)
                    NavigationLink("로그인 세션") { SessionsView() }
                    NavigationLink("비밀번호 변경") { AuthFormView(action: .password) }
                    Button("로그아웃") { Task { await model.run { try await model.logout(all: false) } } }
                    Button("모든 세션 로그아웃", role: .destructive) { logoutAll = true }
                    Button("이 기기의 인증 정보 지우기", role: .destructive) { logoutLocal = true }
                } else {
                    LabeledContent("현재 저장 위치", value: "이 기기")
                    Button("서버 설정 및 계정 연결") { server = true }
                    Button("기존 서버 기록 가져오기") { legacy = true }
                }
            }
            Section("알림") {
                Toggle("일정 종료 알림", isOn: Binding(get: { model.endAlerts }, set: { enabled in
                    Task { if enabled { await requestNotificationAccess(model) }; await model.run { await model.setEndAlerts(enabled) } }
                })).disabled(model.busy)
                Button("알림 표시 허용") { Task { await requestNotificationAccess(model); await model.run { await model.updateNotifications() } } }
                Button("iOS 알림 설정 열기") {
                    if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) }
                }
            }
        }
        .navigationTitle("설정")
        .disabled(model.busy)
        .sheet(isPresented: $server) { NavigationStack { ServerView() } }
        .sheet(isPresented: $legacy) { NavigationStack { LegacyImportView() } }
        .confirmationDialog("모든 기기에서 로그아웃할까요?", isPresented: $logoutAll, titleVisibility: .visible) {
            Button("모든 세션 로그아웃", role: .destructive) { Task { await model.run { try await model.logout(all: true) } } }
        }
        .confirmationDialog("이 기기의 인증 정보를 지울까요?", isPresented: $logoutLocal, titleVisibility: .visible) {
            Button("인증 정보 지우기", role: .destructive) { Task { await model.run { try await model.signOutLocally() } } }
        } message: { Text("서버의 로그인 세션은 유지됩니다.") }
    }
}

struct ServerView: View {
    @EnvironmentObject private var model: DiaryModel
    @Environment(\.dismiss) private var dismiss
    @State private var address = ""
    @State private var accountMode = false

    var body: some View {
        Form {
            OperationFeedback()
            Section("저장 방식") {
                Picker("저장 방식", selection: $accountMode) {
                    Text("이 기기").tag(false)
                    Text("계정으로 사용").tag(true)
                }
                .pickerStyle(.segmented)
            }
            Section("연결") {
                TextField(accountMode ? "https://서버주소" : "서버 주소 (선택)", text: $address)
                    .textContentType(.URL).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
            }
            Section {
                Text(accountMode ? "계정 데이터는 공통 서버에서 읽고 저장합니다. 기기 기록은 기존 저장소에 보존됩니다." :
                    "일상 기록은 기기에 저장됩니다. 서버를 설정하면 AI와 기존 서버 기록 가져오기를 사용할 수 있습니다.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
        }
        .navigationTitle("서버 설정")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { address = model.origin; accountMode = model.accountMode }
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("취소") { dismiss() } }
            ToolbarItem(placement: .confirmationAction) {
                Button("저장") { Task { await model.run { try await model.configure(address, account: accountMode); dismiss() } } }
                    .disabled(model.busy || (accountMode && address.trimmed.isEmpty))
            }
        }
    }
}

struct LegacyImportView: View {
    @EnvironmentObject private var model: DiaryModel
    @Environment(\.dismiss) private var dismiss
    @State private var value = ""
    @State private var confirmed = false

    var body: some View {
        Form {
            OperationFeedback()
            TextField("기존 설치 ID (UUID)", text: $value).textInputAutocapitalization(.never).autocorrectionDisabled()
            Text("설정한 서버의 일정·시간표·후기·일기·대화를 기기에 복사합니다. 서버 원본과 현재 기기의 기존 일기를 유지합니다.")
            Button("가져오기") { confirmed = true }
                .disabled(model.busy || UUID(uuidString: value.trimmed) == nil)
        }
        .navigationTitle("기존 기록 가져오기")
        .toolbar { Button("닫기") { dismiss() }.disabled(model.busy) }
        .confirmationDialog("기존 설치 기록을 복사할까요?", isPresented: $confirmed, titleVisibility: .visible) {
            Button("기기에 복사") {
                guard let id = UUID(uuidString: value.trimmed) else { return }
                Task { await model.run { try await model.importLegacy(id); dismiss(); model.notice = "가져오기가 완료되었습니다." } }
            }
        }
    }
}

struct SignInView: View {
    @EnvironmentObject private var model: DiaryModel
    @State private var server = false

    var body: some View {
        Form {
            OperationFeedback()
            AuthFields(action: .login)
            Section("계정 관리") {
                ForEach(AuthAction.entryActions) { action in
                    NavigationLink(action.title) { AuthFormView(action: action) }
                }
            }
            Section {
                Button("서버 설정") { server = true }
                Button("이 기기의 기록 열기") {
                    Task { await model.run { try await model.configure(model.origin, account: false) } }
                }
            }
        }
        .navigationTitle("Life Diary")
        .sheet(isPresented: $server) { NavigationStack { ServerView() } }
    }
}

enum AuthAction: String, Identifiable {
    case login = "mobile/login", signup = "register", verify, resend = "verify-resend"
    case recover = "verify-recovery", requestReset = "reset-request", reset, password
    var id: String { rawValue }
    static let entryActions: [Self] = [.signup, .verify, .resend, .recover, .requestReset, .reset]
    var title: String {
        switch self {
        case .login: "로그인"
        case .signup: "회원가입"
        case .verify: "이메일 인증"
        case .resend: "인증 메일 다시 받기"
        case .recover: "이메일 인증 복구"
        case .requestReset: "비밀번호 재설정 메일 받기"
        case .reset: "비밀번호 재설정"
        case .password: "비밀번호 변경"
        }
    }
    var needsEmail: Bool { [.login, .signup, .resend, .requestReset].contains(self) }
    var needsToken: Bool { [.verify, .recover, .reset].contains(self) }
    var needsPassword: Bool { [.login, .signup, .recover, .reset, .password].contains(self) }
}

struct AuthFormView: View {
    let action: AuthAction
    var body: some View {
        Form { AuthFields(action: action) }
            .navigationTitle(action.title)
            .navigationBarTitleDisplayMode(.inline)
    }
}

struct AuthFields: View {
    @EnvironmentObject private var model: DiaryModel
    let action: AuthAction
    @State private var email = ""
    @State private var token = ""
    @State private var password = ""
    @State private var current = ""

    var body: some View {
        Section {
            if action.needsEmail {
                TextField("이메일", text: $email).textContentType(.emailAddress).keyboardType(.emailAddress)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
            }
            if action.needsToken {
                SecureField("이메일에서 받은 토큰", text: $token).textInputAutocapitalization(.never).autocorrectionDisabled()
            }
            if action == .password { SecureField("현재 비밀번호", text: $current).textContentType(.password) }
            if action.needsPassword {
                SecureField(action == .login ? "비밀번호" : "새 비밀번호 (15자 이상)", text: $password)
                    .textContentType(action == .login ? .password : .newPassword)
            }
            Button(action.title, action: submit).disabled(model.busy || !valid)
            if model.busy { ProgressView() }
        }
    }
    private var valid: Bool {
        (!action.needsEmail || (!email.trimmed.isEmpty && email.utf16.count <= 254)) &&
        (!action.needsToken || (1...128).contains(token.trimmed.utf16.count)) &&
        (!action.needsPassword || ((action == .login ? 1 : 15)...128).contains(password.utf16.count)) &&
        (action != .password || (1...128).contains(current.utf16.count))
    }
    private func submit() {
        var body: [String: String] = [:]
        if action.needsEmail { body["email"] = email.trimmed }
        if action.needsToken { body["token"] = token.trimmed }
        if action.needsPassword { body[action == .password ? "newPassword" : "password"] = password }
        if action == .password { body["currentPassword"] = current }
        Task {
            await model.run {
                try await model.auth(action.rawValue, payload: body)
                password = ""
                current = ""
                token = ""
                switch action {
                case .login: break
                case .signup, .resend, .requestReset: model.notice = "해당 이메일로 받은 안내를 확인하세요."
                default: model.notice = "처리되었습니다. 이제 로그인할 수 있습니다."
                }
            }
        }
    }
}

struct SessionsView: View {
    @EnvironmentObject private var model: DiaryModel
    @State private var sessions: [LoginSession] = []
    @State private var selected: LoginSession?
    @State private var initialized = false

    var body: some View {
        List {
            if sessions.isEmpty {
                if model.busy { ProgressView("세션 불러오는 중") }
                else if initialized { ContentUnavailableView("로그인 세션 없음", systemImage: "person.crop.circle") }
                else { Button("다시 불러오기") { Task { await load() } } }
            }
            ForEach(sessions) { session in
                VStack(alignment: .leading) {
                    Text(session.channel == "WEB" ? "웹" : "모바일")
                    Text("최근 사용 \(instant(session.lastUsedAt)?.formatted() ?? session.lastUsedAt)").font(.caption)
                    Text("만료 \(instant(session.expiresAt)?.formatted() ?? session.expiresAt)").font(.caption)
                    if session.revoked { Text("종료됨").font(.caption).foregroundStyle(.secondary) }
                }
                .swipeActions {
                    if !session.revoked { Button("종료", role: .destructive) { selected = session } }
                }
            }
        }
        .navigationTitle("로그인 세션")
        .task { await load() }
        .refreshable { await load() }
        .confirmationDialog("이 세션을 종료할까요?", isPresented: Binding(get: { selected != nil }, set: { if !$0 { selected = nil } })) {
            Button("세션 종료", role: .destructive) {
                guard let id = selected?.id else { return }
                Task { await model.run { try await model.revoke(id); sessions = try await model.sessions() } }
            }
        }
    }

    private func load() async {
        await model.run { sessions = try await model.sessions(); initialized = true }
    }
}
