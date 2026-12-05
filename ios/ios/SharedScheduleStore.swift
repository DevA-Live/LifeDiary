import Combine
import CryptoKit
import Foundation
import Network

struct SharedSchedule: Codable {
    var title: String
    var timeType = "DATE_ONLY"
    var date: String?
    var endDateExclusive: String?
    var startAt: String?
    var endAt: String?
    var zoneId: String?
    var category = "OTHER"
    var status = "UPCOMING"
    var memo = ""
    var location = ""
    var notificationEnabled = false

    enum CodingKeys: String, CodingKey {
        case title, timeType, date, endDateExclusive, startAt, endAt, zoneId
        case category, status, memo, location, notificationEnabled
    }

    // The sync contract requires explicit nulls, including for unused time fields.
    func encode(to encoder: Encoder) throws {
        var fields = encoder.container(keyedBy: CodingKeys.self)
        try fields.encode(title, forKey: .title)
        try fields.encode(timeType, forKey: .timeType)
        try fields.encode(date, forKey: .date)
        try fields.encode(endDateExclusive, forKey: .endDateExclusive)
        try fields.encode(startAt, forKey: .startAt)
        try fields.encode(endAt, forKey: .endAt)
        try fields.encode(zoneId, forKey: .zoneId)
        try fields.encode(category, forKey: .category)
        try fields.encode(status, forKey: .status)
        try fields.encode(memo, forKey: .memo)
        try fields.encode(location, forKey: .location)
        try fields.encode(notificationEnabled, forKey: .notificationEnabled)
    }
}

struct SharedRow: Codable, Identifiable {
    let id: String
    let revision: String
    let deleted: Bool
    let payload: SharedSchedule?
}

struct SharedOperation: Codable, Identifiable {
    var operationId = UUID().uuidString.lowercased()
    var entityType = "SCHEDULE"
    var entityId: String
    var action: String
    var baseRevision: String?
    var payload: SharedSchedule?
    var id: String { operationId }

    enum CodingKeys: String, CodingKey {
        case operationId, entityType, entityId, action, baseRevision, payload
    }

    func encode(to encoder: Encoder) throws {
        var fields = encoder.container(keyedBy: CodingKeys.self)
        try fields.encode(operationId, forKey: .operationId)
        try fields.encode(entityType, forKey: .entityType)
        try fields.encode(entityId, forKey: .entityId)
        try fields.encode(action, forKey: .action)
        try fields.encode(baseRevision, forKey: .baseRevision)
        try fields.encode(payload, forKey: .payload)
    }
}

struct SharedPull: Decodable {
    let records: [SharedRow]
    let cursor: String
}

struct SharedAck: Decodable {
    let operationId: String
    let record: SharedRow
}

struct SharedState: Codable {
    var cursor = "0"
    var records: [String: SharedRow] = [:]
    var outbox: [SharedOperation] = []
    var conflicts: Set<String> = []

    var visibleRows: [SharedRow] {
        var rows = records.filter { !$0.value.deleted }
        for operation in outbox where !conflicts.contains(operation.id) {
            if records[operation.entityId]?.deleted == true { continue }
            if operation.action == "DELETE" {
                rows.removeValue(forKey: operation.entityId)
            } else {
                rows[operation.entityId] = SharedRow(id: operation.entityId, revision: operation.baseRevision ?? "0",
                                                     deleted: false, payload: operation.payload)
            }
        }
        return rows.values.sorted { $0.id < $1.id }
    }
}

@MainActor protocol SharedScheduleTransport {
    func pullSchedules(_ cursor: String, account: UUID) async throws -> SharedPull
    func pushSchedule(_ operation: SharedOperation, account: UUID) async throws -> SharedAck
}

@MainActor final class SharedScheduleStore: ObservableObject {
    @Published private(set) var state = SharedState()
    @Published private(set) var busy = false
    @Published private(set) var message: String?

    private let network: NWPathMonitor?
    private let repository: any SharedScheduleTransport
    private let account: UUID
    private let file: URL
    private var active = true
    private var syncAgain = false

    init(repository: any SharedScheduleTransport, account: UUID, namespace: String,
         directory: URL? = nil, monitorConnectivity: Bool = true) throws {
        self.repository = repository
        self.account = account
        let root = try directory ?? FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                           appropriateFor: nil, create: true)
            .appendingPathComponent("ScheduleSync", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        let name = SHA256.hash(data: Data(namespace.utf8)).map { String(format: "%02x", $0) }.joined()
        file = root.appendingPathComponent(name + ".json")
        if FileManager.default.fileExists(atPath: file.path) {
            state = try JSONDecoder().decode(SharedState.self, from: Data(contentsOf: file))
        }
        network = monitorConnectivity ? NWPathMonitor() : nil
        network?.pathUpdateHandler = { [weak self] path in
            guard path.status == .satisfied else { return }
            Task { @MainActor [weak self] in await self?.sync() }
        }
        network?.start(queue: DispatchQueue(label: "LifeDiary.schedule-network"))
    }

    deinit { network?.cancel() }

    // A request from a signed-out session can finish after another store reopens this file.
    func stop() {
        active = false
        network?.cancel()
    }

    private func commit(_ next: SharedState) throws {
        guard active else { throw CancellationError() }
        try JSONEncoder().encode(next).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        state = next
    }

    func enqueue(_ operation: SharedOperation) throws {
        guard !state.outbox.contains(where: { $0.entityId == operation.entityId }) else {
            throw AppError("먼저 이 일정의 미전송 변경 또는 충돌을 해결하세요.")
        }
        guard state.records[operation.entityId]?.deleted != true else { throw AppError("이미 삭제된 일정입니다.") }
        var next = state
        next.outbox.append(operation)
        try commit(next)
        if busy { syncAgain = true }
    }

    func canRetry(_ operation: SharedOperation) -> Bool {
        // A zero cursor after a conflict means the authoritative snapshot has not arrived yet.
        state.conflicts.contains(operation.id) && state.cursor != "0" && operation.action != "CREATE" &&
            state.records[operation.entityId]?.deleted == false
    }

    func resolve(_ operation: SharedOperation, useLocal: Bool) throws {
        guard state.conflicts.contains(operation.id), let saved = state.outbox.first(where: { $0.id == operation.id }) else {
            throw AppError("이미 처리된 충돌입니다.")
        }
        var next = state
        next.outbox.removeAll { $0.id == saved.id }
        next.conflicts.remove(saved.id)
        if useLocal {
            guard canRetry(saved), let row = next.records[saved.entityId] else {
                throw AppError("서버의 최신 일정을 확인하세요. 삭제된 일정은 복원할 수 없습니다.")
            }
            var retry = saved
            retry.operationId = UUID().uuidString.lowercased()
            retry.baseRevision = row.revision
            next.outbox.append(retry)
        }
        try commit(next)
        if busy { syncAgain = true }
    }

    func sync() async {
        guard active else { return }
        if busy {
            syncAgain = true
            return
        }
        busy = true
        defer { busy = false }
        repeat {
            syncAgain = false
            do {
                try await synchronizeOnce()
                message = nil
            } catch {
                if active { message = "동기화 실패: 미전송 내용은 계정별로 보존됩니다. \(error.localizedDescription)" }
            }
        } while active && syncAgain
    }

    private func synchronizeOnce() async throws {
        // Resolve the sendable set before awaiting. An already-conflicted operation can
        // be discarded or replaced by the user while an unrelated push is in flight.
        let pending = state.outbox.filter { !state.conflicts.contains($0.id) }
        for operation in pending {
            try checkActive()
            do {
                let receipt = try await repository.pushSchedule(operation, account: account)
                guard receipt.operationId == operation.id, receipt.record.id == operation.entityId,
                      receipt.record.deleted == (operation.action == "DELETE"),
                      (receipt.record.payload == nil) == receipt.record.deleted,
                      let revision = Int64(receipt.record.revision), revision > 0 else {
                    throw AppError("서버 응답이 보낸 일정 변경과 일치하지 않습니다.")
                }
                var next = state
                let prior = next.records[receipt.record.id]
                if revision > (prior.flatMap { Int64($0.revision) } ?? 0) {
                    next.records[receipt.record.id] = receipt.record
                }
                next.outbox.removeAll { $0.id == operation.id }
                // Only a pull may advance the cursor. Other clients may have written between pushes.
                try commit(next)
            } catch let failure as APIError where [400, 404, 409, 410].contains(failure.status) {
                var next = state
                next.conflicts.insert(operation.id)
                next.cursor = "0"
                try commit(next)
            }
        }

        try checkActive()
        let pull: SharedPull
        do {
            pull = try await repository.pullSchedules(state.cursor, account: account)
        } catch let failure as APIError where failure.status == 409 && state.cursor != "0" {
            var reset = state
            reset.cursor = "0"
            try commit(reset)
            pull = try await repository.pullSchedules("0", account: account)
        }
        var next = state
        if next.cursor == "0" { next.records.removeAll() }
        for row in pull.records { next.records[row.id] = row }
        next.cursor = pull.cursor
        try commit(next)
    }

    private func checkActive() throws {
        guard active else { throw CancellationError() }
        try Task.checkCancellation()
    }
}
