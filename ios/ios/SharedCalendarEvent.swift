import Foundation

extension SharedRow {
    var calendarEvent: Event? {
        guard !deleted, var event = payload?.event else { return nil }
        event.sharedID = id
        event.sharedRevision = revision
        return event
    }
}

extension SharedSchedule {
    var event: Event? {
        guard let category = Category(rawValue: category), let status = EventStatus(rawValue: status) else { return nil }
        return Event(title: title, startAt: startAt, endAt: endAt, date: date, location: location, memo: memo,
                     category: category, status: status, notificationEnabled: notificationEnabled,
                     zoneId: zoneId, endDateExclusive: endDateExclusive)
    }
}

extension Event {
    var sharedPayload: SharedSchedule {
        let timed = startAt != nil
        return SharedSchedule(title: title, timeType: timed ? "TIMED" : (endDateExclusive == nil ? "DATE_ONLY" : "ALL_DAY"),
                              date: date, endDateExclusive: timed ? nil : endDateExclusive,
                              startAt: startAt, endAt: endAt, zoneId: timed ? (zoneId ?? TimeZone.current.identifier) : nil,
                              category: category.rawValue, status: status.rawValue,
                              memo: memo ?? "", location: location ?? "", notificationEnabled: notificationEnabled)
    }
}
