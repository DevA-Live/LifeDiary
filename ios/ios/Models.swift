import Foundation

func calendar(in zone: TimeZone = .current) -> Calendar {
    var value = Calendar(identifier: .gregorian)
    value.timeZone = zone
    value.firstWeekday = 2
    return value
}

func dayKey(_ date: Date, in zone: TimeZone = .current) -> String {
    let parts = calendar(in: zone).dateComponents([.year, .month, .day], from: date)
    return String(format: "%04d-%02d-%02d", parts.year!, parts.month!, parts.day!)
}

func dayDate(_ key: String, in zone: TimeZone = .current) -> Date? {
    let parts = key.split(separator: "-").compactMap { Int($0) }
    guard parts.count == 3 else { return nil }
    let date = calendar(in: zone).date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2]))
    return date.flatMap { dayKey($0, in: zone) == key ? $0 : nil }
}

func instant(_ value: String?) -> Date? {
    guard let value else { return nil }
    return (try? Date.ISO8601FormatStyle(includingFractionalSeconds: true).parse(value))
        ?? (try? Date.ISO8601FormatStyle().parse(value))
}

func stamp(_ date: Date) -> String { date.formatted(.iso8601) }

extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}

enum Category: String, CaseIterable, Codable {
    case school = "SCHOOL", work = "WORK", appointment = "APPOINTMENT"
    case exercise = "EXERCISE", personal = "PERSONAL", other = "OTHER"
    var label: String {
        switch self {
        case .school: "학교"
        case .work: "업무"
        case .appointment: "약속"
        case .exercise: "운동"
        case .personal: "개인"
        case .other: "기타"
        }
    }
}

enum EventStatus: String, Codable {
    case upcoming = "UPCOMING", inProgress = "IN_PROGRESS", completed = "COMPLETED", canceled = "CANCELED"
    var active: Bool { self != .completed && self != .canceled }
}

enum Mood: String, Codable, CaseIterable {
    case positive = "POSITIVE", neutral = "NEUTRAL", negative = "NEGATIVE"
    var label: String {
        switch self {
        case .positive: "좋음"
        case .neutral: "보통"
        case .negative: "아쉬움"
        }
    }
}

struct Event: Codable, Identifiable, Equatable {
    var id: Int64 = 0
    var title = ""
    var startAt: String?
    var endAt: String?
    var date: String?
    var location: String? = ""
    var memo: String? = ""
    var category: Category = .other
    var status: EventStatus = .upcoming
    var notificationEnabled = false
    var routineId: Int64?
    var updatedAt: String?
    var sharedID: String?
    var sharedRevision: String?
    var zoneId: String?
    var endDateExclusive: String?

    // Numeric schedule IDs remain the keys for existing review and AI endpoints.
    var calendarID: String { sharedID ?? String(id) }

    var start: Date? { instant(startAt) }
    var end: Date? { instant(endAt) }
    var day: String { start.map { dayKey($0) } ?? date ?? "" }
    var statusLabel: String {
        if status == .completed { return "완료" }
        if status == .canceled { return "취소됨" }
        if let end, end <= .now { return "종료 · 완료 확인 대기" }
        if let start, start <= .now { return "진행 중" }
        return "예정"
    }
    var timeLabel: String {
        if let date, let endDateExclusive, let end = dayDate(endDateExclusive),
           let last = calendar().date(byAdding: .day, value: -1, to: end) {
            return date == dayKey(last) ? "종일" : "종일 · \(date) – \(dayKey(last))"
        }
        guard let start else { return "시간 미지정" }
        return start.formatted(.dateTime.month().day().hour().minute()) + (end.map { " – " + $0.formatted(.dateTime.month().day().hour().minute()) } ?? " · 종료 미정")
    }
    func occurs(on date: Date) -> Bool {
        if let first = self.date, let endDateExclusive {
            let day = dayKey(date)
            return first <= day && day < endDateExclusive
        }
        guard let start, let end,
              let interval = calendar().dateInterval(of: .day, for: date) else { return day == dayKey(date) }
        return start < interval.end && end > interval.start
    }
    func conflicts(in events: [Event]) -> [Event] {
        guard status != .canceled, let start, let end else { return [] }
        return events.filter {
            guard $0.calendarID != calendarID, $0.status != .canceled, let otherStart = $0.start, let otherEnd = $0.end else { return false }
            return start < otherEnd && otherStart < end
        }.sorted { ($0.start ?? .distantPast) < ($1.start ?? .distantPast) }
    }
    func validated(forSharedCalendar: Bool = false) throws -> Event {
        var value = self
        if !forSharedCalendar {
            value.title = title.trimmed
            value.location = location?.trimmed
            value.memo = memo?.trimmed
        }
        // Shared schedules count Unicode code points and retain the exact text from other clients.
        func length(_ text: String) -> Int { forSharedCalendar ? text.unicodeScalars.count : text.utf16.count }
        guard !value.title.trimmed.isEmpty, length(value.title) <= 200,
              length(value.memo ?? "") <= 4000, length(value.location ?? "") <= 300,
              startAt == nil || start != nil, endAt == nil || end != nil,
              start != nil || date.flatMap({ dayDate($0) }) != nil,
              end.map({ finish in start.map { $0 < finish } ?? false }) ?? true else {
            throw AppError("제목, 날짜 및 시작·종료 시간을 확인하세요.")
        }
        if endAt == nil && sharedID == nil { value.notificationEnabled = false }
        if let endDateExclusive {
            guard startAt == nil, let date, dayDate(endDateExclusive) != nil, date < endDateExclusive else {
                throw AppError("종일 일정의 종료일을 확인하세요.")
            }
        }
        return value
    }

    var input: EventInput {
        EventInput(title: title, startAt: startAt, endAt: endAt, date: date,
                   location: location, memo: memo, category: category, status: status,
                   notificationEnabled: notificationEnabled)
    }
}

struct EventInput: Codable {
    var title: String
    var startAt: String?
    var endAt: String?
    var date: String?
    var location: String?
    var memo: String?
    var category: Category?
    var status: EventStatus?
    var notificationEnabled: Bool?
}

struct Review: Codable, Equatable {
    var eventId: Int64?
    var mood: Mood?
    var quickMemo: String?
}

struct ReviewEnvelope: Decodable { let review: Review }

struct Diary: Codable, Identifiable, Equatable {
    var id: String { date }
    var date: String
    var title: String
    var content: String
    var mood: Mood?
    var generatedByAi: Bool
    var updatedAt: String?
    enum CodingKeys: String, CodingKey { case date, title, content, mood, generatedByAi, updatedAt }
    var input: DiaryInput { DiaryInput(title: title, content: content, mood: mood, generatedByAi: generatedByAi) }
}

struct DiaryInput: Codable {
    var title: String
    var content: String
    var mood: Mood?
    var generatedByAi: Bool
}

struct Slot: Codable, Hashable {
    var day: Int
    var startMinute: Int
    var endMinute: Int
}

struct Routine: Codable, Identifiable {
    var id: Int64? = nil
    var title = ""
    var daysMask = 1
    var startMinute = 540
    var endMinute = 600
    var startsOn = dayKey(.now)
    var endsOn = dayKey(calendar().date(byAdding: .weekOfYear, value: 16, to: .now) ?? .now)
    var zoneId = TimeZone.current.identifier
    var location: String? = ""
    var memo: String? = ""
    var category: Category = .other
    var notificationEnabled = false
    var times: [Slot]?
    var slots: [Slot] {
        times ?? (0..<7).filter { daysMask & (1 << $0) != 0 }
            .map { Slot(day: $0, startMinute: startMinute, endMinute: endMinute) }
    }
}

enum ContextKind: String, Codable {
    case calendar = "CALENDAR", review = "EVENT_REVIEW", diary = "DIARY", general = "GENERAL"
}

struct AIContext: Codable {
    var type: ContextKind
    var date: String
    var eventId: Int64? = nil
    var zoneId = TimeZone.current.identifier
}

struct Conversation: Codable, Identifiable {
    var id: Int64
    var contextType: ContextKind
    var date: String
    var eventId: Int64?
    var zoneId: String
    var context: AIContext { AIContext(type: contextType, date: date, eventId: eventId, zoneId: zoneId) }
}

struct Message: Codable, Identifiable {
    var id: Int64
    var role: String
    var content: String
}

struct Proposal: Codable, Identifiable {
    var id: Int64
    var action: String
    var eventId: Int64?
    var inputJson: String?
    var state: String
    var expiresAt: String?
    var expected: Event?
    var input: EventInput? {
        guard let inputJson else { return nil }
        return try? JSONDecoder().decode(EventInput.self, from: Data(inputJson.utf8))
    }
}

struct Chat: Codable {
    var conversation: Conversation
    var messages: [Message]
    var proposals: [Proposal]
}

struct DeviceAnswer: Decodable {
    var reply: String
    var proposal: Change?
    struct Change: Decodable {
        var action: String
        var eventId: Int64?
        var input: EventInput?
    }
}

struct DevicePrompt: Encodable {
    var date: String
    var zoneId: String
    var message: String?
    var events: [Event]
    var reviews: [Review]
    var history: [Turn]
    var confirmedMood: Mood?
    var contextType: ContextKind
    var eventId: Int64?
    var diary: Diary?
    struct Turn: Encodable { var role: String; var content: String }
}

struct AppError: LocalizedError {
    var errorDescription: String?
    init(_ message: String) { errorDescription = message }
}
