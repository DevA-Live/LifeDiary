import Foundation

@main struct SeedNotification {
    static func main() throws {
        guard CommandLine.arguments.count == 2 else { throw AppError("Expected an isolated SQLite path") }
        let path = URL(fileURLWithPath: CommandLine.arguments[1])
        guard !FileManager.default.fileExists(atPath: path.path) else { throw AppError("Test fixture path already exists") }
        try FileManager.default.createDirectory(at: path.deletingLastPathComponent(), withIntermediateDirectories: true)
        var records = DeviceRecords()
        let now = Date.now
        let start = now.addingTimeInterval(-3700)
        let end = now.addingTimeInterval(-100)
        records.events = [Event(id: records.nextID(), title: "QA ended schedule", startAt: stamp(start), endAt: stamp(end),
                                date: dayKey(start), notificationEnabled: true)]
        try LocalDatabase(url: path).save(records)
    }
}
