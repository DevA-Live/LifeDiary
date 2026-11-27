import Foundation
import SQLite3

struct DeviceRecords: Codable {
    var sequence: Int64 = 1_000_000_000
    var events: [Event] = []
    var reviews: [Int64: Review] = [:]
    var diaries: [Diary] = []
    var routines: [Routine] = []
    var chats: [Chat] = []
    var exceptions: [Int64: Set<String>] = [:]
    var imports: Set<String> = []
    var editedOccurrences: Set<Int64> = []

    mutating func nextID() -> Int64 {
        sequence += 1
        return sequence
    }

    mutating func updateRoutine(_ input: Routine, now: Date = .now) throws {
        var routine = input
        routine.title = routine.title.trimmed
        let oldTitle = routines.first { $0.id == routine.id }?.title.trimmed
        let group = routines.filter { $0.title.trimmed == routine.title || $0.title.trimmed == oldTitle }
        let id = routine.id ?? group.first?.id ?? nextID()
        if routine.id == nil {
            routine.times = Array(Set(group.flatMap(\.slots) + routine.slots))
        }
        routine.id = id
        guard let zone = TimeZone(identifier: routine.zoneId),
              let first = dayDate(routine.startsOn, in: zone), let last = dayDate(routine.endsOn, in: zone)
        else { throw AppError("시간대와 반복 기간을 확인하세요.") }
        let cal = calendar(in: zone)
        guard let span = cal.dateComponents([.day], from: first, to: last).day, (0...730).contains(span) else {
            throw AppError("반복 기간은 최대 2년입니다.")
        }
        let slots = routine.slots.sorted { ($0.day, $0.startMinute, $0.endMinute) < ($1.day, $1.startMinute, $1.endMinute) }
        guard !slots.isEmpty, slots.allSatisfy({ (0...6).contains($0.day) && (0...1439).contains($0.startMinute) && (1...1440).contains($0.endMinute - $0.startMinute) }) else {
            throw AppError("요일과 시작·종료 시간을 확인하세요.")
        }
        routine.times = slots
        routine.daysMask = slots.reduce(0) { $0 | (1 << $1.day) }
        routine.startMinute = slots[0].startMinute
        routine.endMinute = slots[0].endMinute
        let groupIDs = Set(group.compactMap(\.id)).union([id])
        let protected = Set(reviews.keys).union(editedOccurrences)
        events.removeAll { event in
            guard let routineID = event.routineId, groupIDs.contains(routineID) else { return false }
            return (event.start ?? .distantPast) > now && event.status.active && !protected.contains(event.id)
        }
        for index in events.indices {
            if let routineID = events[index].routineId, groupIDs.contains(routineID) {
                events[index].routineId = id
            }
        }
        for legacy in groupIDs where legacy != id {
            if let values = exceptions.removeValue(forKey: legacy) { exceptions[id, default: []].formUnion(values) }
        }
        var existing = exceptions[id] ?? []
        for event in events where event.routineId == id {
            if let start = event.start {
                let key = occurrenceKey(for: event, start: start, zone: zone)
                existing.insert(key)
            }
        }
        for offset in 0...span {
            guard let day = cal.date(byAdding: .day, value: offset, to: first) else { continue }
            let key = dayKey(day, in: zone)
            let weekday = (cal.component(.weekday, from: day) + 5) % 7
            for slot in slots where slot.day == weekday && !existing.contains("\(key):\(slot.startMinute):\(slot.endMinute)") {
                func time(_ minute: Int) throws -> Date {
                    guard let target = cal.date(byAdding: .day, value: minute / 1440, to: day) else { throw AppError("날짜를 확인하세요.") }
                    let components = DateComponents(hour: (minute % 1440) / 60, minute: minute % 60, second: 0)
                    let anchor = cal.startOfDay(for: target).addingTimeInterval(-1)
                    let early = cal.nextDate(after: anchor, matching: components, matchingPolicy: .strict, repeatedTimePolicy: .first)
                    let late = cal.nextDate(after: anchor, matching: components, matchingPolicy: .strict, repeatedTimePolicy: .last)
                    guard let early, early == late, cal.isDate(early, inSameDayAs: target) else {
                        throw AppError("반복 기간에 존재하지 않거나 모호한 현지 시각이 있습니다.")
                    }
                    return early
                }
                let start = try time(slot.startMinute)
                guard start > now else { continue }
                let end = try time(slot.endMinute)
                guard end > start else { throw AppError("종료 시간은 시작 이후여야 합니다.") }
                events.append(Event(id: nextID(), title: routine.title, startAt: stamp(start), endAt: stamp(end),
                                    date: key, location: routine.location, memo: routine.memo, category: routine.category,
                                    notificationEnabled: routine.notificationEnabled, routineId: id))
                existing.insert("\(key):\(slot.startMinute):\(slot.endMinute)")
            }
        }
        routines.removeAll { $0.id.map { groupIDs.contains($0) } ?? false }
        routines.append(routine)
    }

    mutating func deleteEvent(_ event: Event) {
        preserveOccurrence(event)
        events.removeAll { $0.id == event.id }
        reviews.removeValue(forKey: event.id)
        editedOccurrences.remove(event.id)
    }

    mutating func preserveOccurrence(_ event: Event, edited: Bool = false) {
        guard let id = event.routineId, let start = event.start,
              let routine = routines.first(where: { $0.id == id }), let zone = TimeZone(identifier: routine.zoneId)
        else { return }
        if edited { editedOccurrences.insert(event.id) }
        exceptions[id, default: []].insert(occurrenceKey(for: event, start: start, zone: zone))
    }

    mutating func resolveProposal(_ id: Int64, conversationID: Int64, apply: Bool, now: Date = .now) throws {
        guard let chatIndex = chats.firstIndex(where: { $0.conversation.id == conversationID }),
              let proposalIndex = chats[chatIndex].proposals.firstIndex(where: { $0.id == id }),
              chats[chatIndex].proposals[proposalIndex].state == "PENDING" else {
            throw AppError("이미 처리되거나 이전 대화의 제안입니다.")
        }
        let pending = chats[chatIndex].proposals[proposalIndex]
        if apply {
            guard let expiry = instant(pending.expiresAt), expiry > now else { throw AppError("제안이 만료됐습니다.") }
            switch pending.action {
            case "DELETE":
                guard let expected = pending.expected, events.contains(expected), expected.id == pending.eventId else {
                    throw AppError("대상 일정이 변경되었습니다.")
                }
                deleteEvent(expected)
            case "CREATE", "UPDATE":
                guard let input = pending.input else { throw AppError("제안에 일정 정보가 없습니다.") }
                let expected = pending.expected
                if pending.action == "UPDATE" {
                    guard let expected, events.contains(expected), expected.id == pending.eventId else {
                        throw AppError("대상 일정이 변경되었습니다.")
                    }
                }
                // Validate before changing the occurrence or allocating an ID.
                var event = try Event(title: input.title, startAt: input.startAt, endAt: input.endAt,
                                      date: input.date, location: input.location, memo: input.memo,
                                      category: input.category ?? .other, status: input.status ?? .upcoming,
                                      notificationEnabled: input.notificationEnabled ?? false,
                                      routineId: expected?.routineId, updatedAt: stamp(now)).validated()
                if pending.action == "UPDATE", let expected {
                    event.id = expected.id
                    preserveOccurrence(expected, edited: true)
                    events.removeAll { $0.id == expected.id }
                } else { event.id = nextID() }
                events.append(event)
            default: throw AppError("지원하지 않는 제안입니다.")
            }
        }
        chats[chatIndex].proposals[proposalIndex].state = apply ? "APPLIED" : "CANCELED"
    }

    private func occurrenceKey(for event: Event, start: Date, zone: TimeZone) -> String {
        let cal = calendar(in: zone)
        let time = cal.dateComponents([.hour, .minute], from: start)
        let startMinute = (time.hour ?? 0) * 60 + (time.minute ?? 0)
        let endMinute: Int
        if let end = event.end {
            let parts = cal.dateComponents([.hour, .minute], from: end)
            let dayOffset = cal.dateComponents([.day], from: cal.startOfDay(for: start), to: cal.startOfDay(for: end)).day ?? 0
            endMinute = dayOffset * 1440 + (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
        } else { endMinute = startMinute }
        return "\(dayKey(start, in: zone)):\(startMinute):\(endMinute)"
    }

}

final class LocalDatabase {
    private let db: OpaquePointer

    init(url: URL? = nil, filename: String = "LifeDiary.sqlite") throws {
        let location: URL
        if let url { location = url }
        else {
            let directory = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                       appropriateFor: nil, create: true)
            location = directory.appending(path: filename)
        }
        var handle: OpaquePointer?
        guard sqlite3_open(location.path, &handle) == SQLITE_OK, let handle else {
            sqlite3_close(handle)
            throw AppError("기기 저장소를 열지 못했습니다.")
        }
        if sqlite3_exec(handle, "CREATE TABLE IF NOT EXISTS records (id INTEGER PRIMARY KEY CHECK(id=1), body BLOB NOT NULL)", nil, nil, nil) != SQLITE_OK {
            sqlite3_close(handle)
            throw AppError("기기 저장소를 초기화하지 못했습니다.")
        }
        db = handle
    }

    deinit { sqlite3_close(db) }

    func load() throws -> DeviceRecords {
        try statement("SELECT body FROM records WHERE id=1") { query in
            switch sqlite3_step(query) {
            case SQLITE_DONE: return DeviceRecords()
            case SQLITE_ROW:
                guard let bytes = sqlite3_column_blob(query, 0) else { throw AppError("기록을 읽지 못했습니다.") }
                return try JSONDecoder().decode(DeviceRecords.self, from: Data(bytes: bytes, count: Int(sqlite3_column_bytes(query, 0))))
            default: throw AppError("기록을 읽지 못했습니다.")
            }
        }
    }

    func save(_ records: DeviceRecords) throws {
        let data = try JSONEncoder().encode(records)
        try statement("INSERT INTO records VALUES (1, ?) ON CONFLICT(id) DO UPDATE SET body=excluded.body") { query in
            try data.withUnsafeBytes { bytes in
                guard let size = Int32(exactly: bytes.count),
                      sqlite3_bind_blob(query, 1, bytes.baseAddress, size, nil) == SQLITE_OK,
                      sqlite3_step(query) == SQLITE_DONE else { throw AppError("기기 기록을 저장하지 못했습니다.") }
                sqlite3_reset(query)
                sqlite3_clear_bindings(query)
            }
        }
    }

    private func statement<T>(_ sql: String, _ run: (OpaquePointer) throws -> T) throws -> T {
        var query: OpaquePointer?
        defer { sqlite3_finalize(query) }
        guard sqlite3_prepare_v2(db, sql, -1, &query, nil) == SQLITE_OK, let query else {
            throw AppError("기기 저장소 요청을 준비하지 못했습니다.")
        }
        return try run(query)
    }
}
