import SwiftUI

struct SharedSchedulesView: View {
    @ObservedObject var store: SharedScheduleStore
    @State private var resolution: SharedOperation?
    @State private var error: String?

    var body: some View {
        List {
            Section {
                Button("동기화 / 새로고침") { Task { await store.sync() } }
                    .disabled(store.busy)
                if store.busy { ProgressView("동기화 중") }
                Text("미전송 \(store.state.outbox.count)개")
                if let message = store.message { Text(message).foregroundStyle(.secondary) }
            }

            if !store.state.outbox.isEmpty {
                Section("미전송 / 충돌 보관함") {
                    ForEach(store.state.outbox) { operation in
                        VStack(alignment: .leading, spacing: 6) {
                            let server = store.state.records[operation.entityId]
                            Text(operation.payload?.title ?? server?.payload?.title ?? operation.entityId)
                            Text(actionLabel(operation.action)).font(.caption).foregroundStyle(.secondary)
                            if store.state.conflicts.contains(operation.id) {
                                Button("충돌 해결") { resolution = operation }
                            }
                        }
                    }
                }
            }
        }
        .navigationTitle("계정 일정 동기화")
        .refreshable { await store.sync() }
        .sheet(item: $resolution) { operation in
            NavigationStack {
                List {
                    Section("내 변경") {
                        if let payload = operation.payload { snapshot(payload) }
                        else { Text("일정 삭제") }
                    }
                    Section("서버 버전") {
                        if let payload = store.state.records[operation.entityId]?.payload { snapshot(payload) }
                        else if store.state.records[operation.entityId]?.deleted == true { Text("삭제된 일정") }
                        else { Text("서버 일정을 확인할 수 없습니다.") }
                    }
                    Section {
                        Button("서버 버전 사용 (내 변경 버림)", role: .destructive) { resolve(operation, useLocal: false) }
                        if store.canRetry(operation) {
                            Button("내 변경 다시 적용") { resolve(operation, useLocal: true) }
                        }
                    }
                }
                .navigationTitle("충돌 해결")
                .toolbar { Button("닫기") { resolution = nil } }
            }
        }
        .alert("동기화", isPresented: Binding(get: { error != nil }, set: { if !$0 { error = nil } })) {
            Button("확인") { error = nil }
        } message: { Text(error ?? "") }
    }

    @ViewBuilder private func snapshot(_ payload: SharedSchedule) -> some View {
        Text(payload.title)
        if let event = payload.event {
            Text(event.day + " · " + event.timeLabel)
            Text(event.category.label + " · " + event.statusLabel)
        }
        if !payload.location.isEmpty { LabeledContent("장소", value: payload.location) }
        if !payload.memo.isEmpty { Text(payload.memo) }
        if payload.endAt != nil { LabeledContent("종료 알림", value: payload.notificationEnabled ? "켬" : "끔") }
    }

    private func actionLabel(_ action: String) -> String {
        switch action {
        case "CREATE": "일정 추가"
        case "UPDATE": "일정 수정"
        case "DELETE": "일정 삭제"
        default: action
        }
    }

    private func resolve(_ operation: SharedOperation, useLocal: Bool) {
        do {
            try store.resolve(operation, useLocal: useLocal)
            resolution = nil
            Task { await store.sync() }
        } catch {
            resolution = nil
            self.error = error.localizedDescription
        }
    }
}
