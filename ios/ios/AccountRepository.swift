import Foundation

/// Existing V2 account contract. The backend derives ownership from the bearer session.
@MainActor struct AccountRepository: SharedScheduleTransport {
    private let api: API
    private let prefix = "api/v2/"

    init(origin: URL, testProfile: UUID? = nil) {
        let service = "com.lifediary.ios.auth" + (testProfile.map { ".test.\($0)" } ?? "")
        api = API(origin: origin, keychainService: service)
    }

    func restoreSession() throws -> Bool { try api.restore() }
    func clearSession() throws { try api.clear() }

    func signIn(_ payload: [String: String]) async throws {
        let tokens: Tokens = try await api.send(prefix + "auth/mobile/login", payload, signed: false)
        try api.store(tokens)
    }

    func performAuth(_ action: String, payload: [String: String]) async throws {
        let _: Empty = try await api.send(prefix + "auth/" + action, payload, signed: action == "password")
    }

    func profile() async throws -> Account { try await api.get(prefix + "auth/me") }
    func sessions() async throws -> [LoginSession] { try await api.get(prefix + "auth/sessions") }
    func revoke(_ id: UUID) async throws { try await api.act(prefix + "auth/sessions/\(id)", "DELETE") }
    func logout(all: Bool) async throws {
        try await api.act(prefix + (all ? "auth/logout-all" : "auth/logout"), "POST")
    }

    func pullSchedules(_ cursor: String, account: UUID) async throws -> SharedPull {
        try await api.get(prefix + "sync/pull", query: [URLQueryItem(name: "cursor", value: cursor)], expectedAccount: account)
    }
    func pushSchedule(_ operation: SharedOperation, account: UUID) async throws -> SharedAck {
        try await api.send(prefix + "sync/push", "POST", operation, expectedAccount: account)
    }
    func schedules() async throws -> [Event] { try await api.get(prefix + "schedules") }
    func schedule(_ id: Int64) async throws -> Event { try await api.get(schedulePath(id)) }
    func save(_ event: Event) async throws -> Event {
        if event.id == 0 { return try await api.send(prefix + "schedules", event.input) }
        return try await api.send(schedulePath(event.id), "PUT", event.input)
    }
    func deleteSchedule(_ id: Int64) async throws { try await api.act(schedulePath(id), "DELETE") }

    func review(_ id: Int64) async throws -> Review? {
        let result: ReviewEnvelope = try await api.get(schedulePath(id) + "/review")
        return result.review.mood == nil ? nil : result.review
    }
    func saveReview(_ review: Review, eventID: Int64) async throws {
        struct Input: Encodable { let mood: Mood?; let quickMemo: String }
        let _: Review = try await api.send(schedulePath(eventID) + "/review", "PUT",
                                           Input(mood: review.mood, quickMemo: review.quickMemo ?? ""))
    }

    func diaries() async throws -> [Diary] { try await api.get(prefix + "diaries") }
    func diary(_ day: String) async throws -> Diary? {
        do { return try await api.get(diaryPath(day)) }
        catch let error as APIError where error.status == 404 { return nil }
    }
    func save(_ diary: Diary) async throws -> Diary {
        try await api.send(diaryPath(diary.date), "PUT", diary.input)
    }
    func deleteDiary(_ day: String) async throws { try await api.act(diaryPath(day), "DELETE") }

    func routines() async throws -> [Routine] { try await api.get(prefix + "routines") }
    func save(_ routine: Routine) async throws -> Routine {
        let input = try V2RoutineInput(routine)
        if let id = routine.id { return try await api.send(prefix + "routines/\(id)", "PUT", input) }
        return try await api.send(prefix + "routines", input)
    }
    func deleteRoutine(_ id: Int64) async throws { try await api.act(prefix + "routines/\(id)", "DELETE") }

    func conversations() async throws -> [Conversation] { try await api.get(prefix + "ai/conversations") }
    func chat(_ id: Int64) async throws -> Chat { try await api.get(prefix + "ai/conversations/\(id)") }
    func sendMessage(_ message: String, context: AIContext, conversationID: Int64?) async throws -> Chat {
        struct Input: Encodable {
            let conversationId: Int64?
            let context: AIContext
            let message: String
        }
        return try await api.send(prefix + "ai/chat", Input(conversationId: conversationID, context: context, message: message))
    }
    func confirm(_ id: Int64, apply: Bool) async throws -> Proposal {
        try await api.send(prefix + "ai/proposals/\(id)/confirm", ["confirmed": apply])
    }
    func draft(_ context: AIContext, chatID: Int64?) async throws -> Diary {
        struct Input: Encodable { let context: AIContext; let conversationId: Int64? }
        return try await api.send(prefix + "ai/diary-draft", Input(context: context, conversationId: chatID))
    }

    private func schedulePath(_ id: Int64) -> String { prefix + "schedules/\(id)" }
    private func diaryPath(_ day: String) -> String { prefix + "diaries/\(day)" }
}

/// V2 has one time pair per routine. Reject representations it cannot round-trip.
struct V2RoutineInput: Encodable {
    let title: String
    let daysMask: Int
    let startMinute: Int
    let endMinute: Int
    let startsOn: String
    let endsOn: String
    let zoneId: String
    let location: String?
    let memo: String?
    let category: Category
    let notificationEnabled: Bool

    init(_ routine: Routine) throws {
        let slots = routine.slots
        guard let first = slots.first, slots.allSatisfy({
            (0...6).contains($0.day) && $0.startMinute == first.startMinute && $0.endMinute == first.endMinute
        }) else { throw AppError("계정 서버는 요일별 다른 시간과 하루 여러 시간을 저장할 수 없습니다.") }
        title = routine.title
        daysMask = slots.reduce(0) { $0 | (1 << $1.day) }
        startMinute = first.startMinute
        endMinute = first.endMinute
        startsOn = routine.startsOn
        endsOn = routine.endsOn
        zoneId = routine.zoneId
        location = routine.location
        memo = routine.memo
        category = routine.category
        notificationEnabled = routine.notificationEnabled
    }
}
