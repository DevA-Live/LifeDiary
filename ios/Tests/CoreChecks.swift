import Foundation

struct CheckFailure: Error {
    let detail: String
    init(_ detail: String) { self.detail = detail }
}

func expect(_ value: Bool, _ detail: String) throws {
    if !value { throw CheckFailure(detail) }
}

@main struct CoreChecks {
    @MainActor static func main() async throws {
        try datesAndConflicts()
        try repetitionAndExceptions()
        try sqliteRoundTrip()
        try proposalConfirmation()
        try serverContracts()
        print("5 core check groups passed")
        try await SharedScheduleChecks.run()
    }

    private static func datesAndConflicts() throws {
        let localDay = dayDate("2026-12-05")!
        let tomorrow = calendar().date(byAdding: .day, value: 1, to: localDay)!
        let dateOnly = try Event(title: " 날짜 기록 ", date: "2026-12-05").validated()
        try expect(dateOnly.title == "날짜 기록" && dateOnly.startAt == nil, "Date-only validation invented an instant")
        try expect(dateOnly.occurs(on: localDay) && !dateOnly.occurs(on: tomorrow), "Date-only display")
        try expect(dayDate("2026-02-30") == nil && instant("2026-11-27T01:12:05.123456Z") != nil, "Date and server instant parsing")
        let event = Event(id: 1, title: "Overnight", startAt: stamp(tomorrow.addingTimeInterval(-1800)),
                          endAt: stamp(tomorrow.addingTimeInterval(3600)), date: "2026-12-05")
        try expect(event.occurs(on: localDay) && event.occurs(on: tomorrow), "Overnight drawing")
        let overlap = Event(id: 2, title: "Overlap", startAt: stamp(tomorrow), endAt: stamp(tomorrow.addingTimeInterval(7200)))
        let adjacent = Event(id: 3, title: "Adjacent", startAt: event.endAt, endAt: overlap.endAt)
        let openEnd = Event(id: 4, title: "Open", startAt: event.startAt)
        let canceled = Event(id: 5, title: "Canceled", startAt: event.startAt, endAt: event.endAt, status: .canceled)
        try expect(event.conflicts(in: [event, adjacent, canceled, openEnd, overlap]).map(\.id) == [2], "Half-open conflict and cancellation rules")
        do {
            _ = try Event(title: "Malformed", startAt: "nonsense", date: "2026-12-05").validated()
            throw CheckFailure("Malformed instant accepted")
        } catch is AppError {}
    }

    private static func repetitionAndExceptions() throws {
        let now = instant("2026-11-01T00:00:00Z")!
        var records = DeviceRecords()
        var routine = Routine(title: "Weekly", startsOn: "2026-11-02", endsOn: "2026-11-15",
                              zoneId: "Asia/Seoul", times: [Slot(day: 0, startMinute: 1380, endMinute: 1500)])
        try records.updateRoutine(routine, now: now)
        routine.times = [Slot(day: 3, startMinute: 900, endMinute: 960)]
        try records.updateRoutine(routine, now: now)
        try expect(records.routines.count == 1 && records.routines[0].slots.count == 2 && records.events.count == 4, "Same-name routine did not combine slots")
        let deleted = records.events.first { $0.date == "2026-11-02" }!
        let moved = records.events.first { $0.date == "2026-11-05" }!
        records.deleteEvent(deleted)
        records.preserveOccurrence(moved, edited: true)
        records.events[records.events.firstIndex { $0.id == moved.id }!].location = "Edited place"
        let overnight = records.events.first { $0.date == "2026-11-09" }!
        try expect(overnight.end!.timeIntervalSince(overnight.start!) == 7200, "Overnight slot duration")
        records.reviews[overnight.id] = Review(eventId: overnight.id, mood: .positive, quickMemo: "검증")
        try records.updateRoutine(records.routines[0], now: now)
        try expect(records.events.count == 3 && records.events.contains { $0.id == moved.id && $0.location == "Edited place" }, "Occurrence exceptions after rule update")
        try expect(records.events.contains { $0.id == overnight.id }, "Reviewed occurrence lost")
        do {
            try records.updateRoutine(Routine(title: "DST", startsOn: "2027-03-14", endsOn: "2027-03-14",
                                              zoneId: "America/New_York", times: [Slot(day: 6, startMinute: 150, endMinute: 225)]), now: now)
            throw CheckFailure("Nonexistent DST time accepted")
        } catch is AppError {}
        do {
            try records.updateRoutine(Routine(title: "DST repeat", startsOn: "2027-11-07", endsOn: "2027-11-07",
                                              zoneId: "America/New_York", times: [Slot(day: 6, startMinute: 90, endMinute: 180)]), now: now)
            throw CheckFailure("Ambiguous DST time accepted")
        } catch is AppError {}
    }

    private static func sqliteRoundTrip() throws {
        let directory = URL(fileURLWithPath: NSTemporaryDirectory()).appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let path = directory.appending(path: "records.sqlite")
        let db = try LocalDatabase(url: path)
        try expect(db.load().events.isEmpty, "New local database was not empty")
        var state = DeviceRecords()
        let id = state.nextID()
        state.events = [Event(id: id, title: "시간 미지정", date: "2026-11-27")]
        state.diaries = [Diary(date: "2026-11-27", title: "일기", content: "저장한 기록", generatedByAi: false)]
        state.reviews[id] = Review(eventId: id, mood: .neutral, quickMemo: "메모")
        let chat = Conversation(id: state.nextID(), contextType: .review, date: "2026-11-27", eventId: id, zoneId: "Asia/Seoul")
        state.chats = [Chat(conversation: chat, messages: [Message(id: state.nextID(), role: "user", content: "직접 입력")], proposals: [])]
        try db.save(state)
        let restored = try LocalDatabase(url: path).load()
        try expect(restored.events == state.events && restored.diaries == state.diaries, "SQLite events or diaries lost")
        try expect(restored.reviews[id]?.quickMemo == "메모" && restored.chats.first?.messages.first?.content == "직접 입력", "SQLite chat or review lost")
        try expect(restored.sequence == state.sequence, "SQLite sequence not persisted")
    }

    private static func proposalConfirmation() throws {
        let now = instant("2026-11-27T00:00:00Z")!
        let event = Event(id: 12, title: "Current event", date: "2026-11-27")
        let conversation = Conversation(id: 19, contextType: .calendar, date: "2026-11-27", zoneId: "Asia/Seoul")
        let sample = String(decoding: try JSONEncoder().encode(event.input), as: UTF8.self)
        let create = Proposal(id: 1, action: "CREATE", eventId: event.id, inputJson: sample, state: "PENDING",
                              expiresAt: stamp(now.addingTimeInterval(900)))
        let delete = Proposal(id: 2, action: "DELETE", eventId: event.id, state: "PENDING",
                              expiresAt: stamp(now.addingTimeInterval(900)), expected: event)
        var expired = delete
        expired.id = 3
        expired.expiresAt = stamp(now)
        var records = DeviceRecords(events: [event], chats: [Chat(conversation: conversation, messages: [], proposals: [create, delete, expired])])
        try expect(records.events == [event], "Pending proposal changed data")
        try records.resolveProposal(1, conversationID: conversation.id, apply: true, now: now)
        try expect(records.events.count == 2 && records.events.first == event, "Create proposal reused an existing ID")
        for id: Int64 in [1, 3] {
            do { try records.resolveProposal(id, conversationID: conversation.id, apply: true, now: now); throw CheckFailure("Applied or expired proposal accepted") }
            catch is AppError {}
        }
        records.events[0].title = "Changed since suggestion"
        do { try records.resolveProposal(2, conversationID: conversation.id, apply: true, now: now); throw CheckFailure("Stale proposal accepted") }
        catch is AppError {}
        try records.resolveProposal(2, conversationID: conversation.id, apply: false, now: now)
        try expect(records.events.count == 2 && records.chats[0].proposals[1].state == "CANCELED", "Decline mutated the calendar")
    }

    @MainActor
    private static func serverContracts() throws {
        let decoder = JSONDecoder()
        let tokens = try decoder.decode(Tokens.self, from: Data(#"{"accessToken":"opaque","refreshToken":"opaque-refresh","expiresIn":600}"#.utf8))
        try expect(tokens.refreshToken == "opaque-refresh", "Token DTO")
        let missingReview = try decoder.decode(ReviewEnvelope.self, from: Data(#"{"review":{}}"#.utf8))
        try expect(missingReview.review.mood == nil, "Empty review envelope")
        let diary = try decoder.decode(Diary.self, from: Data(#"{"id":5,"date":"2026-11-27","title":"Diary","content":"Evidence","mood":null,"generatedByAi":true}"#.utf8))
        try expect(diary.id == "2026-11-27" && diary.mood == nil && diary.generatedByAi, "Server diary and AI draft wire compatibility")
        let proposal = try decoder.decode(Proposal.self, from: Data(#"{"id":8,"action":"CREATE","inputJson":"{\"title\":\"Event\",\"date\":\"2026-11-27\"}","state":"PENDING","expiresAt":"2026-11-27T03:30:00Z"}"#.utf8))
        try expect(proposal.input?.date == "2026-11-27" && proposal.state == "PENDING", "Account proposal payload")
        var routine = Routine(title: "Shared", times: [Slot(day: 1, startMinute: 900, endMinute: 975),
                                                       Slot(day: 3, startMinute: 990, endMinute: 1035)])
        do { _ = try V2RoutineInput(routine); throw CheckFailure("Lossy routine serialization accepted") }
        catch is AppError {}
        routine.times?[1] = Slot(day: 3, startMinute: 900, endMinute: 975)
        let supported = try V2RoutineInput(routine)
        try expect(supported.daysMask == 10 && supported.startMinute == 900, "Lossless V2 routine conversion")
        let address = try API.address("https://localhost:8443/", account: true)
        try expect(address.appending(path: "api/v2/auth/me").absoluteString == "https://localhost:8443/api/v2/auth/me", "Account route construction")
        for address in ["http://localhost:8080", "https://user:password@localhost", "https://localhost/extra", "https://localhost/?x=1"] {
            do { _ = try API.address(address, account: true); throw CheckFailure("Invalid account origin accepted") }
            catch is AppError {}
        }
    }
}
