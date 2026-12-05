import SwiftUI
import Combine

@MainActor final class DiaryModel: ObservableObject {
    @Published private(set) var events: [Event] = []
    @Published private(set) var routines: [Routine] = []
    @Published private(set) var diaries: [Diary] = []
    @Published private(set) var conversations: [Conversation] = []
    @Published private(set) var account: Account?
    @Published private(set) var scheduleStore: SharedScheduleStore?
    @Published private(set) var accountMode = false
    @Published private(set) var loaded = false
    @Published private(set) var busy = false
    @Published var error: String?
    @Published var notice: String?
    @Published private(set) var endAlerts: Bool

    private var db: LocalDatabase?
    private var local = DeviceRecords()
    private var remote: AccountRepository?
    private var scheduleSubscription: AnyCancellable?
    private var numericEvents: [Event] = []
    private var refreshingNotifications = false
    private var notificationsChanged = false
    private let prefs: UserDefaults
    private let testProfile: UUID?
    var origin: String { prefs.string(forKey: "origin") ?? "" }
    var needsLogin: Bool { accountMode && account == nil }
    var namespace: String { namespace(for: account) }
    private func namespace(for account: Account?) -> String {
        let scope = account.map { "\(origin)|\($0.id.uuidString)" } ?? "device"
        return testProfile.map { "test|\($0)|" + scope } ?? scope
    }

    init() {
        #if DEBUG
        testProfile = ProcessInfo.processInfo.environment["LIFEDIARY_TEST_PROFILE"].flatMap(UUID.init(uuidString:))
        #else
        testProfile = nil
        #endif
        prefs = testProfile.flatMap { UserDefaults(suiteName: "LifeDiaryTest.\($0)") } ?? .standard
        endAlerts = prefs.object(forKey: "endAlerts") as? Bool ?? true
    }

    func run(_ operation: () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        error = nil
        do { try await operation() }
        catch is CancellationError {}
        catch {
            if error is ExpiredSession {
                try? remote?.clearSession()
                account = nil
                clearLists()
                await updateNotifications()
            }
            self.error = message(for: error)
        }
    }

    private func message(for error: Error) -> String {
        guard let network = error as? URLError else { return error.localizedDescription }
        return switch network.code {
        case .notConnectedToInternet, .networkConnectionLost:
            "네트워크 연결을 확인한 뒤 다시 시도하세요."
        case .cannotFindHost, .cannotConnectToHost, .dnsLookupFailed:
            "Life Diary 서버에 연결할 수 없습니다. 주소와 서버 실행 상태를 확인하세요."
        case .serverCertificateUntrusted, .serverCertificateHasBadDate, .serverCertificateHasUnknownRoot,
             .serverCertificateNotYetValid, .secureConnectionFailed:
            "Life Diary 서버의 HTTPS 인증서를 확인하세요."
        case .timedOut:
            "서버 응답 시간이 초과되었습니다. 서버를 확인한 뒤 다시 시도하세요."
        default: network.localizedDescription
        }
    }

    func start() async throws {
        if db == nil {
            let storage = try LocalDatabase(filename: testProfile.map { "LifeDiaryTest.\($0).sqlite" } ?? "LifeDiary.sqlite")
            local = try storage.load()
            db = storage
        }
        accountMode = prefs.bool(forKey: "accountMode")
        loaded = true
        if accountMode {
            clearLists()
            let repository = try AccountRepository(origin: API.address(origin, account: true), testProfile: testProfile)
            remote = repository
            if try repository.restoreSession() { try await identify() }
        } else { publishDevice() }
        await updateNotifications()
    }

    func configure(_ address: String, account targetMode: Bool) async throws {
        let url = address.trimmed.isEmpty && !targetMode ? nil : try API.address(address, account: targetMode)
        if account != nil { throw AppError("서버를 변경하려면 먼저 로그아웃하세요.") }
        prefs.set(url?.absoluteString ?? "", forKey: "origin")
        prefs.set(targetMode, forKey: "accountMode")
        remote = nil
        try await start()
    }

    func auth(_ action: String, payload: [String: String]) async throws {
        let repository = try accountRepository()
        if action == "mobile/login" {
            try await repository.signIn(payload)
            try await identify()
            try await refresh()
        } else {
            try await repository.performAuth(action, payload: payload)
            if action == "password" { try await signOutLocally() }
        }
    }

    private func identify() async throws {
        do {
            let repository = try accountRepository()
            let profile = try await repository.profile()
            clearLists()
            let store = try SharedScheduleStore(repository: repository, account: profile.id,
                                                namespace: namespace(for: profile))
            account = profile
            scheduleStore = store
            scheduleSubscription = store.$state.sink { [weak self] state in
                self?.publishAccountEvents(state)
            }
        } catch let failure as APIError where failure.status == 401 {
            try remote?.clearSession()
            account = nil
            clearLists()
            throw failure
        }
    }

    func logout(all: Bool) async throws {
        try await accountRepository().logout(all: all)
        try await signOutLocally()
    }

    func signOutLocally() async throws {
        try remote?.clearSession()
        account = nil
        clearLists()
        await updateNotifications()
    }

    func sessions() async throws -> [LoginSession] { try await accountRepository().sessions() }
    func revoke(_ id: UUID) async throws { try await accountRepository().revoke(id) }

    private func accountRepository() throws -> AccountRepository {
        guard accountMode, let remote else { throw AppError("계정 서버를 설정하세요.") }
        return remote
    }

    private func deviceAPI() throws -> API {
        guard !origin.isEmpty else { throw AppError("설정에서 Life Diary 서버 주소를 입력하세요.") }
        return try API(origin: API.address(origin, account: false))
    }

    func refresh() async throws {
        if !accountMode { publishDevice(); await updateNotifications(); return }
        if account == nil {
            guard try accountRepository().restoreSession() else { return }
            try await identify()
        }
        let repository = try accountRepository()
        guard let store = scheduleStore else { throw ExpiredSession() }
        async let sync: Void = store.sync()
        async let schedules = repository.schedules()
        async let timetable = repository.routines()
        async let journal = repository.diaries()
        async let chats = repository.conversations()
        let snapshot = try await (schedules, timetable, journal, chats, sync)
        guard scheduleStore === store else { return }
        numericEvents = snapshot.0
        publishAccountEvents(store.state)
        routines = snapshot.1
        diaries = snapshot.2
        conversations = snapshot.3
        await updateNotifications()
    }

    private func clearLists() {
        scheduleSubscription = nil
        scheduleStore?.stop()
        scheduleStore = nil
        numericEvents = []
        events = []
        routines = []
        diaries = []
        conversations = []
    }

    private func publishDevice() {
        events = local.events
        routines = local.routines
        diaries = local.diaries.sorted { $0.date > $1.date }
        conversations = local.chats.map(\.conversation).sorted { $0.id > $1.id }
    }

    private func publishAccountEvents(_ state: SharedState) {
        let updated = numericEvents + state.visibleRows.compactMap { $0.calendarEvent }
        guard updated != events else { return }
        events = updated
        Task { await updateNotifications() }
    }

    private func commit(_ edit: (inout DeviceRecords) throws -> Void) throws {
        guard let db else { throw AppError("기기 저장소를 다시 열어 주세요.") }
        var next = local
        try edit(&next)
        try db.save(next)
        local = next
        publishDevice()
    }

    private func assertCurrent(_ expected: Event) async throws {
        let current = try await accountRepository().schedule(expected.id)
        // The server computes IN_PROGRESS at read time. Compare stored data and revision.
        var baseline = expected
        if baseline.status.active && current.status.active { baseline.status = current.status }
        guard baseline == current else { throw AppError("일정이 다른 곳에서 변경되었습니다. 새로고침한 뒤 다시 시도하세요.") }
    }

    func saveEvent(_ input: Event, expected: Event? = nil, createNumericEvent: Bool = false) async throws {
        let shared = accountMode && ((expected == nil && !createNumericEvent) || input.sharedID != nil)
        var value = try input.validated(forSharedCalendar: shared)
        if shared {
            try queueSchedule(value, action: expected == nil ? "CREATE" : "UPDATE", expected: expected)
        } else if accountMode {
            if let expected { try await assertCurrent(expected) }
            let saved = try await accountRepository().save(value)
            numericEvents.removeAll { $0.id == saved.id }
            numericEvents.append(saved)
            if let store = scheduleStore { publishAccountEvents(store.state) }
        } else {
            try commit { records in
                if value.id == 0 { value.id = records.nextID() }
                else {
                    guard let previous = records.events.first(where: { $0.id == value.id }),
                          expected == nil || previous == expected else { throw AppError("일정이 변경되었습니다.") }
                    if previous.routineId != nil {
                        records.preserveOccurrence(previous, edited: true)
                    }
                }
                value.updatedAt = stamp(.now)
                records.events.removeAll { $0.id == value.id }
                records.events.append(value)
            }
        }
        if !value.status.active { try Notifications.setReminder(nil, for: value, namespace: namespace) }
        await updateNotifications()
    }

    func deleteEvent(_ event: Event) async throws {
        if accountMode && event.sharedID != nil {
            try queueSchedule(event, action: "DELETE", expected: event)
        } else if accountMode {
            try await assertCurrent(event)
            try await accountRepository().deleteSchedule(event.id)
            numericEvents.removeAll { $0.id == event.id }
            if let store = scheduleStore { publishAccountEvents(store.state) }
        } else { try commit { $0.deleteEvent(event) } }
        try Notifications.setReminder(nil, for: event, namespace: namespace)
        await updateNotifications()
    }

    private func queueSchedule(_ event: Event, action: String, expected: Event?) throws {
        guard let store = scheduleStore else { throw ExpiredSession() }
        let id = event.sharedID ?? UUID().uuidString.lowercased()
        let operation = SharedOperation(entityId: id, action: action, baseRevision: expected?.sharedRevision,
                                        payload: action == "DELETE" ? nil : event.sharedPayload)
        try store.enqueue(operation)
        Task { await store.sync() }
    }

    func review(_ event: Event) async throws -> Review? {
        guard event.sharedID == nil else { throw AppError("공유 일정은 서버 후기를 지원하지 않습니다.") }
        if accountMode {
            let value = try await accountRepository().review(event.id)
            if value?.mood != nil { Notifications.markReviewed(event, namespace: namespace) }
            return value
        }
        return local.reviews[event.id]
    }

    func saveReview(_ review: Review, for event: Event, expected: Review?) async throws {
        guard event.sharedID == nil else { throw AppError("공유 일정은 서버 후기를 지원하지 않습니다.") }
        guard review.mood != nil, (review.quickMemo ?? "").utf16.count <= 4000 else { throw AppError("감정을 선택하고 메모를 4,000자 이내로 작성하세요.") }
        if accountMode {
            let repository = try accountRepository()
            guard try await repository.review(event.id) == expected else {
                throw AppError("후기가 다른 곳에서 변경되었습니다. 다시 열어 확인하세요.")
            }
            try await repository.saveReview(review, eventID: event.id)
        } else {
            try commit { records in
                guard records.events.contains(where: { $0.id == event.id }), records.reviews[event.id] == expected else {
                    throw AppError("일정 또는 후기가 변경되었습니다. 다시 열어 확인하세요.")
                }
                records.reviews[event.id] = review
            }
        }
        Notifications.markReviewed(event, namespace: namespace)
        await updateNotifications()
    }

    func saveDiary(_ diary: Diary, expected: Diary?) async throws {
        guard !diary.title.trimmed.isEmpty, !diary.content.trimmed.isEmpty,
              diary.title.utf16.count <= 200, diary.content.utf16.count <= 12000
        else { throw AppError("제목과 본문을 확인하세요.") }
        var saved = diary
        if accountMode {
            try await assertDiary(diary.date, expected: expected)
            saved = try await accountRepository().save(diary)
            diaries.removeAll { $0.date == saved.date }
            diaries.append(saved)
        } else {
            try commit {
                guard $0.diaries.first(where: { $0.date == diary.date }) == expected else { throw AppError("일기가 변경되었습니다.") }
                $0.diaries.removeAll { $0.date == saved.date }
                $0.diaries.append(saved)
            }
        }
    }

    private func assertDiary(_ date: String, expected: Diary?) async throws {
        let current = try await accountRepository().diary(date)
        guard current == expected else { throw AppError("같은 날짜의 일기가 변경되었습니다. 새로고침한 뒤 다시 시도하세요.") }
    }

    func deleteDiary(_ diary: Diary) async throws {
        if accountMode {
            try await assertDiary(diary.date, expected: diary)
            try await accountRepository().deleteDiary(diary.date)
            diaries.removeAll { $0.date == diary.date }
        } else { try commit { $0.diaries.removeAll { $0.date == diary.date } } }
    }

    func saveRoutine(_ routine: Routine) async throws {
        guard !routine.title.trimmed.isEmpty, routine.title.utf16.count <= 200, !routine.slots.isEmpty,
              (routine.location ?? "").utf16.count <= 300, (routine.memo ?? "").utf16.count <= 4000
        else { throw AppError("시간표 이름, 장소, 메모와 반복 시간을 확인하세요.") }
        if accountMode {
            let saved = try await accountRepository().save(routine)
            routines.removeAll { $0.id == saved.id }
            routines.append(saved)
            await refreshAfterMutation()
        } else {
            try commit { try $0.updateRoutine(routine) }
            await updateNotifications()
        }
    }

    func deleteRoutine(_ routine: Routine) async throws {
        guard let id = routine.id else { return }
        if accountMode {
            try await accountRepository().deleteRoutine(id)
            routines.removeAll { $0.id == id }
            await refreshAfterMutation()
        } else {
            try commit { records in
                let ids = Set(records.routines.filter { $0.title.trimmed == routine.title.trimmed }.compactMap(\.id))
                let reviews = Set(records.reviews.keys)
                records.events.removeAll {
                    $0.routineId.map { ids.contains($0) } == true && ($0.start ?? .distantPast) > .now && $0.status.active && !reviews.contains($0.id)
                }
                records.routines.removeAll { $0.id.map { ids.contains($0) } == true }
                for id in ids { records.exceptions.removeValue(forKey: id) }
            }
            await updateNotifications()
        }
    }

    private func refreshAfterMutation() async {
        do { try await refresh() }
        catch { notice = "서버에 저장했습니다. 최신 목록을 가져오려면 새로고침하세요." }
    }

    func chat(_ id: Int64) async throws -> Chat {
        if accountMode { return try await accountRepository().chat(id) }
        guard let chat = local.chats.first(where: { $0.conversation.id == id }) else { throw AppError("대화를 찾을 수 없습니다.") }
        return chat
    }

    func sendMessage(_ text: String, context: AIContext, existing: Chat?) async throws -> Chat {
        let message = text.trimmed
        guard !message.isEmpty, message.utf16.count <= 4000 else { throw AppError("메시지는 1~4,000자로 입력하세요.") }
        if accountMode {
            let chat = try await accountRepository().sendMessage(message, context: context, conversationID: existing?.conversation.id)
            conversations.removeAll { $0.id == chat.conversation.id }
            conversations.insert(chat.conversation, at: 0)
            return chat
        }
        let prior = existing.flatMap { value in local.chats.first { $0.conversation.id == value.conversation.id } }
        if var old = prior {
            for index in old.proposals.indices where old.proposals[index].state == "PENDING" { old.proposals[index].state = "SUPERSEDED" }
            try commit { records in records.chats.removeAll { $0.conversation.id == old.conversation.id }; records.chats.append(old) }
        }
        let request = try prompt(context, message: message, messages: prior?.messages ?? [])
        let answer: DeviceAnswer = try await deviceAPI().send("api/ai/device/chat", request, signed: false)
        var chat = prior ?? Chat(conversation: Conversation(id: 0, contextType: context.type, date: context.date,
                                                             eventId: context.eventId, zoneId: context.zoneId), messages: [], proposals: [])
        try commit { records in
            if chat.conversation.id == 0 { chat.conversation.id = records.nextID() }
            for index in chat.proposals.indices where chat.proposals[index].state == "PENDING" { chat.proposals[index].state = "SUPERSEDED" }
            chat.messages.append(Message(id: records.nextID(), role: "user", content: message))
            chat.messages.append(Message(id: records.nextID(), role: "assistant", content: answer.reply))
            if let proposal = answer.proposal {
                let expected = request.events.first { $0.id == proposal.eventId }
                let input = proposal.input ?? expected?.input
                let serialized = try input.map { String(decoding: try JSONEncoder().encode($0), as: UTF8.self) }
                chat.proposals.append(Proposal(id: records.nextID(), action: proposal.action,
                                               eventId: proposal.eventId, inputJson: serialized, state: "PENDING",
                                               expiresAt: stamp(.now.addingTimeInterval(900)), expected: expected))
            }
            records.chats.removeAll { $0.conversation.id == chat.conversation.id }
            records.chats.append(chat)
        }
        return chat
    }

    func confirm(_ proposal: Proposal, in existing: Chat, apply: Bool) async throws -> Chat {
        let conversation = existing.conversation
        if accountMode {
            let updated = try await accountRepository().confirm(proposal.id, apply: apply)
            if apply { await refreshAfterMutation() }
            var chat = existing
            if let index = chat.proposals.firstIndex(where: { $0.id == updated.id }) {
                chat.proposals[index] = updated
            }
            return chat
        }
        try commit { try $0.resolveProposal(proposal.id, conversationID: conversation.id, apply: apply) }
        await updateNotifications()
        return try await chat(conversation.id)
    }

    func draft(_ context: AIContext, chatID: Int64? = nil) async throws -> Diary {
        if accountMode {
            return try await accountRepository().draft(context, chatID: chatID)
        }
        var daily = context
        daily.type = .diary
        daily.eventId = nil
        let history = local.chats.filter { $0.conversation.date == daily.date }.flatMap(\.messages).sorted { $0.id < $1.id }
        let request = try prompt(daily, message: nil, messages: history)
        return try await deviceAPI().send("api/ai/device/draft", request, signed: false)
    }

    private func prompt(_ context: AIContext, message: String?, messages: [Message]) throws -> DevicePrompt {
        let zone = TimeZone(identifier: context.zoneId) ?? .current
        guard let day = dayDate(context.date, in: zone) else { throw AppError("날짜를 확인하세요.") }
        let date = calendar(in: zone)
        let lower = date.date(byAdding: .day, value: -7, to: day) ?? day
        let upper = date.date(byAdding: .day, value: 8, to: day) ?? day
        func sameDay(_ event: Event) -> Bool {
            guard let start = event.start else { return event.date == context.date }
            return start < (date.date(byAdding: .day, value: 1, to: day) ?? day) && (event.end.map { $0 > day } ?? (start >= day))
        }
        let selected = local.events.filter { event in
            if message == nil { return sameDay(event) }
            if event.id == context.eventId { return true }
            guard let start = event.start ?? event.date.flatMap({ dayDate($0, in: zone) }) else { return false }
            return start >= lower && start < upper
        }.sorted { ($0.id == context.eventId ? 0 : 1, $0.id) < ($1.id == context.eventId ? 0 : 1, $1.id) }
        let events = Array(selected.prefix(60))
        let relevant = events.filter { context.type == .review ? $0.id == context.eventId : sameDay($0) }
        let reviews = relevant.compactMap { local.reviews[$0.id] }
        let moods = Set(reviews.compactMap(\.mood))
        let moodWords: [String: Mood] = ["좋음": .positive, "좋았어요": .positive, "보통": .neutral, "보통이에요": .neutral, "아쉬움": .negative, "아쉬웠어요": .negative]
        let explicit = (messages.filter { $0.role == "user" }.map(\.content) + [message].compactMap { $0 }).compactMap { moodWords[$0.trimmed] }.last
        return DevicePrompt(date: context.date, zoneId: context.zoneId, message: message,
                            events: events, reviews: reviews, history: messages.suffix(40).map { .init(role: $0.role, content: $0.content) },
                            confirmedMood: explicit ?? (moods.count == 1 ? moods.first : nil),
                            contextType: context.type, eventId: context.eventId,
                            diary: context.type == .diary ? local.diaries.first { $0.date == context.date } : nil)
    }

    func importLegacy(_ id: UUID) async throws {
        guard !accountMode else { throw AppError("기기 모드에서 가져오기를 실행하세요.") }
        let service = try deviceAPI()
        let source = "\(service.origin)|\(id.uuidString)"
        guard !local.imports.contains(source) else { throw AppError("이 서버 설치 기록은 이미 가져왔습니다.") }
        let remoteEvents: [Event] = try await service.get("api/schedules", installation: id)
        let remoteRoutines: [Routine] = try await service.get("api/routines", installation: id)
        let remoteDiaries: [Diary] = try await service.get("api/diaries", installation: id)
        let summaries: [Conversation] = try await service.get("api/ai/conversations", installation: id)
        var reviews: [Int64: Review] = [:]
        var chats: [Chat] = []
        for event in remoteEvents {
            let result: ReviewEnvelope = try await service.get("api/schedules/\(event.id)/review", installation: id)
            if result.review.mood != nil { reviews[event.id] = result.review }
        }
        for item in summaries { chats.append(try await service.get("api/ai/conversations/\(item.id)", installation: id)) }
        try commit { records in
            // A different installation may reuse the same numeric IDs.
            var routineIDs: [Int64: Int64] = [:]
            var eventIDs: [Int64: Int64] = [:]
            for var item in remoteRoutines {
                guard let old = item.id else { continue }
                let key = records.nextID()
                routineIDs[old] = key
                item.id = key
                records.routines.append(item)
            }
            for var item in remoteEvents {
                let old = item.id
                item.id = records.nextID()
                eventIDs[old] = item.id
                item.routineId = item.routineId.flatMap { routineIDs[$0] }
                records.events.append(item)
                if var review = reviews[old] { review.eventId = item.id; records.reviews[item.id] = review }
            }
            for entry in remoteDiaries where !records.diaries.contains(where: { $0.date == entry.date }) { records.diaries.append(entry) }
            for var chat in chats {
                chat.conversation.id = records.nextID()
                chat.conversation.eventId = chat.conversation.eventId.flatMap { eventIDs[$0] }
                for index in chat.messages.indices { chat.messages[index].id = records.nextID() }
                for index in chat.proposals.indices {
                    chat.proposals[index].id = records.nextID()
                    chat.proposals[index].eventId = chat.proposals[index].eventId.flatMap { eventIDs[$0] }
                    if chat.proposals[index].state == "PENDING" { chat.proposals[index].state = "SUPERSEDED" }
                }
                records.chats.append(chat)
            }
            records.imports.insert(source)
        }
        await updateNotifications()
    }

    func setEndAlerts(_ value: Bool) async {
        endAlerts = value
        prefs.set(value, forKey: "endAlerts")
        await updateNotifications()
    }

    func updateNotifications() async {
        notificationsChanged = true
        guard !refreshingNotifications else { return }
        refreshingNotifications = true
        repeat {
            notificationsChanged = false
            await Notifications.sync(events: events, namespace: namespace, enabled: endAlerts,
                                     reviewed: accountMode ? [] : Set(local.reviews.keys))
        } while notificationsChanged
        refreshingNotifications = false
    }
}
