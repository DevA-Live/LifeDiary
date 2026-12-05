import Foundation

/// Script individual responses so a transport failure can occur *after* a remote commit.
@MainActor private final class ScriptedTransport: SharedScheduleTransport {
    let account = UUID()
    var pushes: [SharedOperation] = []
    var cursors: [String] = []
    var push: (SharedOperation) async throws -> SharedAck = { _ in throw CheckFailure("Unexpected push") }
    var pull: (String) async throws -> SharedPull = { _ in throw CheckFailure("Unexpected pull") }

    func pullSchedules(_ cursor: String, account: UUID) async throws -> SharedPull {
        guard account == self.account else { throw CheckFailure("Cross-account pull") }
        cursors.append(cursor)
        return try await pull(cursor)
    }

    func pushSchedule(_ operation: SharedOperation, account: UUID) async throws -> SharedAck {
        guard account == self.account else { throw CheckFailure("Cross-account push") }
        pushes.append(operation)
        return try await push(operation)
    }
}

@MainActor enum SharedScheduleChecks {
    static func run() async throws {
        let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        try await reconnectAndReplay(directory)
        try await resolveConflicts(directory)
        try await expiredCursorAndStaleReceipt(directory)
        try await accountSwitchDuringPull(directory)
        try await mutationDuringPull(directory)
        try calendarTimeTypes()
        print("6 UUID sync check groups passed")
    }

    private static func store(_ transport: ScriptedTransport, _ directory: URL,
                              origin: String = "https://localhost:8443") throws -> SharedScheduleStore {
        try SharedScheduleStore(repository: transport, account: transport.account,
                                namespace: "\(origin)|\(transport.account.uuidString)",
                                directory: directory, monitorConnectivity: false)
    }

    private static func create(_ title: String) -> SharedOperation {
        SharedOperation(entityId: UUID().uuidString.lowercased(), action: "CREATE",
                        payload: SharedSchedule(title: title, date: "2026-12-05"))
    }

    private static func wire(_ value: SharedOperation) throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        return try encoder.encode(value)
    }

    private static func reconnectAndReplay(_ directory: URL) async throws {
        let transport = ScriptedTransport()
        let create = create("Offline")
        let first = try store(transport, directory)
        try first.enqueue(create)
        transport.push = { _ in throw URLError(.notConnectedToInternet) }
        await first.sync()
        try expect(first.state.outbox.map(\.id) == [create.id] && first.message != nil, "Offline change was acknowledged")
        try expect(first.state.visibleRows.first?.payload?.title == "Offline", "Offline create missing from calendar")
        do {
            try first.enqueue(create)
            throw CheckFailure("Allowed a pending operation to be overwritten")
        } catch is AppError {}
        first.stop()

        let other = try store(ScriptedTransport(), directory)
        let otherOrigin = try store(transport, directory, origin: "https://localhost:9443")
        try expect(other.state.outbox.isEmpty && otherOrigin.state.outbox.isEmpty, "Outbox not scoped to account and origin")

        let restored = try store(transport, directory)
        try expect(try restored.state.outbox.map(wire) == [wire(create)], "Operation changed on disk")
        // A different client wrote before our create committed at revision 2.
        let peer = SharedRow(id: UUID().uuidString.lowercased(), revision: "1", deleted: false,
                             payload: SharedSchedule(title: "Peer event", date: "2026-12-04"))
        let row = SharedRow(id: create.entityId, revision: "2", deleted: false, payload: create.payload)
        let receipt = SharedAck(operationId: create.id, record: row)
        transport.push = { _ in throw URLError(.networkConnectionLost) }
        await restored.sync()
        try expect(restored.state.outbox.count == 1 && restored.state.cursor == "0", "Lost reply consumed local operation")
        restored.stop()

        let retry = try store(transport, directory)
        transport.push = { _ in receipt }
        transport.pull = { _ in SharedPull(records: [peer, row], cursor: "2") }
        await retry.sync()
        try expect(retry.message == nil && retry.state.outbox.isEmpty && retry.state.visibleRows.count == 2, "Reconnect lost a record")
        try expect(transport.cursors == ["0"], "Push receipt advanced pull cursor")
        let attempts = try transport.pushes.map(wire)
        let expectedRequest = try wire(create)
        try expect(attempts == Array(repeating: expectedRequest, count: 3), "Replay changed UUID or payload")
        let body = try JSONSerialization.jsonObject(with: wire(create)) as? [String: Any]
        let payload = body?["payload"] as? [String: Any]
        try expect(body?["baseRevision"] is NSNull && payload?["zoneId"] is NSNull && payload?["endAt"] is NSNull,
                   "Create omitted required null fields")

        let deletion = SharedOperation(entityId: row.id, action: "DELETE", baseRevision: row.revision)
        try retry.enqueue(deletion)
        try expect(retry.state.visibleRows.map(\.id) == [peer.id], "Pending delete was still visible")
        let tombstone = SharedRow(id: row.id, revision: "3", deleted: true, payload: nil)
        transport.push = { _ in receipt } // stale HTTP response for a different operation
        await retry.sync()
        try expect(retry.state.outbox.map(\.id) == [deletion.id], "Unrelated receipt acknowledged a delete")
        transport.push = { _ in SharedAck(operationId: deletion.id, record: tombstone) }
        transport.pull = { _ in SharedPull(records: [tombstone], cursor: "3") }
        await retry.sync()
        let deleteBody = try JSONSerialization.jsonObject(with: wire(deletion)) as? [String: Any]
        try expect(deleteBody?["payload"] is NSNull && deleteBody?["baseRevision"] as? String == "2", "Delete wire contract")
        try expect(retry.state.outbox.isEmpty && retry.state.records[row.id]?.deleted == true && retry.state.visibleRows.count == 1,
                   "Successful delete did not persist tombstone")
    }

    private static func resolveConflicts(_ directory: URL) async throws {
        let transport = ScriptedTransport()
        let workspace = try store(transport, directory)
        let original = create("Original")
        let saved = SharedRow(id: original.entityId, revision: "1", deleted: false, payload: original.payload)
        transport.pull = { _ in SharedPull(records: [saved], cursor: "1") }
        await workspace.sync()

        var local = original.payload!
        local.title = "My edits"
        let edit = SharedOperation(entityId: saved.id, action: "UPDATE", baseRevision: "1", payload: local)
        try workspace.enqueue(edit)
        transport.push = { _ in throw APIError(status: 409, code: "REVISION_CONFLICT") }
        transport.pull = { _ in throw URLError(.networkConnectionLost) }
        await workspace.sync()
        try expect(workspace.state.conflicts == [edit.id] && !workspace.canRetry(edit), "Rebased using an unrefreshed revision")
        var peer = local
        peer.title = "Remote edits"
        let newer = SharedRow(id: saved.id, revision: "2", deleted: false, payload: peer)
        transport.pull = { _ in SharedPull(records: [newer], cursor: "2") }
        await workspace.sync()
        try expect(workspace.canRetry(edit) && workspace.state.visibleRows.first?.payload?.title == peer.title,
                   "Conflict lost authoritative values")
        try expect(workspace.state.outbox.first?.payload?.title == local.title, "Conflict lost user edits")
        try workspace.resolve(edit, useLocal: true)
        let rebased = try requireOne(workspace.state.outbox)
        try expect(rebased.operationId != edit.id && rebased.baseRevision == "2" && rebased.payload?.title == local.title,
                   "Local retry reused stale revision or operation ID")
        let updated = SharedRow(id: saved.id, revision: "3", deleted: false, payload: local)
        transport.push = { SharedAck(operationId: $0.id, record: updated) }
        transport.pull = { _ in SharedPull(records: [updated], cursor: "3") }
        await workspace.sync()
        try expect(workspace.state.outbox.isEmpty && workspace.state.records[saved.id]?.revision == "3", "Rebased update not acknowledged")

        let stale = SharedOperation(entityId: saved.id, action: "UPDATE", baseRevision: "3", payload: peer)
        try workspace.enqueue(stale)
        let tombstone = SharedRow(id: saved.id, revision: "4", deleted: true, payload: nil)
        transport.push = { _ in throw APIError(status: 410, code: "DELETED") }
        transport.pull = { _ in SharedPull(records: [tombstone], cursor: "4") }
        await workspace.sync()
        try expect(workspace.state.visibleRows.isEmpty && !workspace.canRetry(stale), "Deleted schedule was visible or offered for retry")
        do {
            try workspace.resolve(stale, useLocal: true)
            throw CheckFailure("Resurrected a deleted schedule")
        } catch is AppError {}
        try workspace.resolve(stale, useLocal: false)
        do {
            try workspace.enqueue(original)
            throw CheckFailure("Requeued a tombstoned UUID")
        } catch is AppError {}
        try expect(workspace.state.conflicts.isEmpty && workspace.state.outbox.isEmpty &&
                    workspace.state.records[saved.id]?.deleted == true, "Keeping the server version lost the tombstone")
    }

    private static func requireOne<T>(_ items: [T]) throws -> T {
        guard items.count == 1, let item = items.first else { throw CheckFailure("Expected exactly one item") }
        return item
    }

    private static func expiredCursorAndStaleReceipt(_ directory: URL) async throws {
        let transport = ScriptedTransport()
        let isolated = directory.appending(path: "cursor")
        let workspace = try store(transport, isolated)
        let original = create("Previously deleted")
        let row = SharedRow(id: original.entityId, revision: "1", deleted: false, payload: original.payload)
        let tombstone = SharedRow(id: row.id, revision: "7", deleted: true, payload: nil)
        transport.pull = { _ in SharedPull(records: [tombstone], cursor: "7") }
        await workspace.sync()
        workspace.stop()
        // A saved outbox may contain an operation whose successful receipt predates a known deletion.
        let path = try requireOne(FileManager.default.contentsOfDirectory(at: isolated, includingPropertiesForKeys: nil))
        var snapshot = try JSONDecoder().decode(SharedState.self, from: Data(contentsOf: path))
        snapshot.outbox = [original]
        try JSONEncoder().encode(snapshot).write(to: path, options: .atomic)

        let restored = try store(transport, isolated)
        transport.push = { _ in SharedAck(operationId: original.id, record: row) }
        transport.pull = { _ in throw URLError(.networkConnectionLost) }
        await restored.sync()
        try expect(restored.state.records[row.id]?.revision == "7" && restored.state.visibleRows.isEmpty &&
                    restored.state.outbox.isEmpty, "Replayed old receipt replaced tombstone")
        let pending = create("Keep after cursor reset")
        try restored.enqueue(pending)
        transport.push = { _ in throw APIError(status: 409, code: "ALREADY_EXISTS") }
        transport.pull = { _ in SharedPull(records: [], cursor: "0") }
        await restored.sync()
        try expect(restored.state.outbox.map(\.id) == [pending.id], "Full pull dropped a conflicting operation")
        // The isolated server restarted from zero while the client still had a later cursor.
        transport.pull = { _ in SharedPull(records: [row], cursor: "1") }
        await restored.sync()
        transport.pull = { cursor in
            if cursor == "1" { throw APIError(status: 409, code: "CURSOR_RESET_REQUIRED") }
            return SharedPull(records: [], cursor: "0")
        }
        await restored.sync()
        try expect(transport.cursors.suffix(2) == ["1", "0"] && restored.message == nil && restored.state.records.isEmpty &&
                    restored.state.outbox.map(\.id) == [pending.id], "Cursor reset lost unsent data or retained obsolete records")
    }

    private static func accountSwitchDuringPull(_ directory: URL) async throws {
        let transport = ScriptedTransport()
        let old = try store(transport, directory)
        let stale = create("Stale session")
        let row = SharedRow(id: stale.entityId, revision: "1", deleted: false, payload: stale.payload)
        let (started, signal) = AsyncStream<Void>.makeStream()
        let (release, unblock) = AsyncStream<Void>.makeStream()
        transport.pull = { _ in
            signal.yield()
            for await _ in release { break }
            return SharedPull(records: [row], cursor: "1")
        }
        let inFlight = Task { await old.sync() }
        for await _ in started { break }
        old.stop()
        let reopened = try store(transport, directory)
        let pending = create("New session")
        try reopened.enqueue(pending)
        unblock.yield()
        await inFlight.value
        // Reopen the same namespace and inspect the durable result, rather than the in-memory view.
        let disk = try store(transport, directory)
        try expect(disk.state.records.isEmpty && disk.state.outbox.map(\.id) == [pending.id],
                   "Stopped store clobbered the reopened account")
        signal.finish()
        unblock.finish()
    }

    private static func mutationDuringPull(_ directory: URL) async throws {
        let transport = ScriptedTransport()
        let workspace = try store(transport, directory)
        let mutation = create("Saved during pull")
        let row = SharedRow(id: mutation.entityId, revision: "1", deleted: false, payload: mutation.payload)
        let (started, signal) = AsyncStream<Void>.makeStream()
        let (release, unblock) = AsyncStream<Void>.makeStream()
        transport.pull = { _ in
            signal.yield()
            for await _ in release { break }
            return SharedPull(records: [], cursor: "0")
        }
        let inFlight = Task { await workspace.sync() }
        for await _ in started { break }
        try workspace.enqueue(mutation)
        transport.pull = { _ in SharedPull(records: [row], cursor: "1") }
        transport.push = { _ in SharedAck(operationId: mutation.id, record: row) }
        unblock.yield()
        await inFlight.value
        try expect(workspace.state.outbox.isEmpty && workspace.state.records[row.id]?.revision == "1" &&
                   transport.pushes.map(\.id) == [mutation.id], "Change queued during synchronization stalled or was sent twice")
        signal.finish()
        unblock.finish()
    }

    private static func calendarTimeTypes() throws {
        let id = UUID().uuidString.lowercased()
        let allDay = SharedSchedule(title: "Two days", timeType: "ALL_DAY", date: "2026-12-05",
                                    endDateExclusive: "2026-12-07", memo: "preserve")
        let timed = SharedSchedule(title: "Overnight", timeType: "TIMED", startAt: "2026-12-05T15:00:00Z",
                                   endAt: "2026-12-05T17:00:00Z", zoneId: "Asia/Seoul",
                                   category: "WORK", status: "COMPLETED", location: "office", notificationEnabled: true)
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        for payload in [allDay, timed, SharedSchedule(title: "No start time", date: "2026-12-05")] {
            let row = SharedRow(id: id, revision: "9", deleted: false, payload: payload)
            guard let event = row.calendarEvent else { throw CheckFailure("Calendar dropped a shared schedule") }
            try expect(event.calendarID == id && event.sharedRevision == "9" &&
                       (try encoder.encode(event.sharedPayload)) == encoder.encode(payload), "Calendar round trip lost schedule fields")
            if payload.timeType == "ALL_DAY" {
                try expect(event.occurs(on: dayDate("2026-12-06")!) && !event.occurs(on: dayDate("2026-12-07")!),
                           "Calendar included exclusive ending day")
            }
        }
    }
}
