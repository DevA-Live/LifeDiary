import SwiftUI
import UserNotifications

struct NotificationRoute: Identifiable, Equatable {
    var id: String
    var isReview: Bool
    var namespace: String
}

final class NotificationDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    @MainActor static var route: NotificationRoute?

    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        return true
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .sound, .list]
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        let info = response.notification.request.content.userInfo
        let eventID = (info["event"] as? String) ?? (info["event"] as? NSNumber)?.stringValue
        guard let id = eventID, let namespace = info["namespace"] as? String else { return }
        let route = NotificationRoute(id: id, isReview: info["review"] as? Bool ?? false, namespace: namespace)
        await MainActor.run {
            Self.route = route
            NotificationCenter.default.post(name: .lifeDiaryNotification, object: nil)
        }
    }
}

extension Notification.Name {
    static let lifeDiaryNotification = Notification.Name("lifeDiaryNotification")
}

@MainActor enum Notifications {
    private static let center = UNUserNotificationCenter.current()
    private static let defaults = UserDefaults.standard

    static func authorize() async throws -> Bool {
        try await center.requestAuthorization(options: [.alert, .sound, .badge])
    }

    static func reminder(for event: Event, namespace: String) -> Date? {
        defaults.dictionary(forKey: "memo|" + namespace)?[event.calendarID] as? Date
    }

    static func setReminder(_ date: Date?, for event: Event, namespace: String) throws {
        if let date, (date <= .now || !event.status.active) { throw AppError("진행 중이거나 예정된 일정의 미래 시각을 선택하세요.") }
        let key = "memo|" + namespace
        var values = defaults.dictionary(forKey: key) ?? [:]
        values[event.calendarID] = date
        defaults.set(values, forKey: key)
        let id = identifier(event, namespace, review: false)
        center.removePendingNotificationRequests(withIdentifiers: [id])
        center.removeDeliveredNotifications(withIdentifiers: [id])
    }

    static func markReviewed(_ event: Event, namespace: String) {
        let id = identifier(event, namespace, review: true)
        defaults.set(true, forKey: "reviewed|" + id)
        center.removePendingNotificationRequests(withIdentifiers: [id])
        center.removeDeliveredNotifications(withIdentifiers: [id])
    }

    private static func identifier(_ event: Event, _ namespace: String, review: Bool) -> String {
        "lifediary|\(review ? "end" : "memo")|\(namespace)|\(event.calendarID)"
    }

    static func sync(events: [Event], namespace: String, enabled: Bool, reviewed: Set<Int64>) async {
        let now = Date.now
        let pending = await center.pendingNotificationRequests()
        let delivered = await center.deliveredNotifications()
        let pendingByID = Dictionary(pending.map { ($0.identifier, $0) }, uniquingKeysWith: { old, _ in old })
        var valid = Set<String>()
        var requests: [(Date, UNNotificationRequest)] = []
        for event in events where event.status.active {
            for review in [true, false] {
                let id = identifier(event, namespace, review: review)
                if review && (!enabled || !event.notificationEnabled || reviewed.contains(event.id) || defaults.bool(forKey: "reviewed|" + id)) { continue }
                guard let at = review ? event.end : reminder(for: event, namespace: namespace) else { continue }
                valid.insert(id)
                if at <= now {
                    if let old = pendingByID[id], old.content.userInfo["at"] as? Double == at.timeIntervalSince1970 {
                        requests.append((at, old))
                        continue
                    }
                    // Catch a recent end once if this end time was never registered.
                    guard review, now.timeIntervalSince(at) < 86_400,
                          defaults.double(forKey: "scheduled|" + id) != at.timeIntervalSince1970,
                          !delivered.contains(where: { $0.request.identifier == id }) else { continue }
                }
                let content = UNMutableNotificationContent()
                content.title = review ? (event.sharedID == nil ? "일정 후기" : "일정 종료") : "메모 리마인드"
                content.body = event.title
                content.sound = .default
                content.userInfo = ["event": event.calendarID, "review": review && event.sharedID == nil,
                                    "namespace": namespace, "at": at.timeIntervalSince1970]
                let trigger: UNNotificationTrigger
                if at > now {
                    let utc = calendar(in: TimeZone(secondsFromGMT: 0)!)
                    let fields: Set<Calendar.Component> = [.year, .month, .day, .hour, .minute, .second, .calendar, .timeZone]
                    trigger = UNCalendarNotificationTrigger(dateMatching: utc.dateComponents(fields, from: at), repeats: false)
                } else { trigger = UNTimeIntervalNotificationTrigger(timeInterval: 1, repeats: false) }
                requests.append((at, UNNotificationRequest(identifier: id, content: content, trigger: trigger)))
            }
        }
        let chosen = Array(requests.sorted { $0.0 < $1.0 }.prefix(64))
        let chosenIDs = Set(chosen.map { $0.1.identifier })
        let obsolete = pending.filter { $0.identifier.hasPrefix("lifediary|") && !chosenIDs.contains($0.identifier) }
        center.removePendingNotificationRequests(withIdentifiers: obsolete.map(\.identifier))
        for request in obsolete where (request.content.userInfo["at"] as? Double ?? 0) > now.timeIntervalSince1970 {
            defaults.removeObject(forKey: "scheduled|" + request.identifier)
        }
        center.removeDeliveredNotifications(withIdentifiers: delivered.map(\.request.identifier).filter { $0.hasPrefix("lifediary|") && !valid.contains($0) })
        let permission = await center.notificationSettings().authorizationStatus
        guard [.authorized, .provisional, .ephemeral].contains(permission) else { return }
        for (_, request) in chosen {
            if let old = pendingByID[request.identifier],
               old.content.body == request.content.body,
               old.content.userInfo["at"] as? Double == request.content.userInfo["at"] as? Double { continue }
            do {
                try await center.add(request)
                defaults.set(request.content.userInfo["at"] as? Double, forKey: "scheduled|" + request.identifier)
            }
            catch { NSLog("Life Diary notification scheduling failed") }
        }
    }
}
