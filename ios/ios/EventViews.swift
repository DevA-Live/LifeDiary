import SwiftUI

struct EventEditor: View {
    @EnvironmentObject private var model: DiaryModel
    @Environment(\.dismiss) private var dismiss
    let expected: Event?
    let createNumericEvent: Bool
    @State private var input: Event
    @State private var day: Date
    @State private var start: Date
    @State private var end: Date
    @State private var timed: Bool
    @State private var hasEnd: Bool
    @State private var allDay: Bool
    @State private var lastDay: Date
    @State private var conflicts: [Event] = []
    @State private var confirmConflict = false
    @State private var discard = false

    init(selected: Date, event: Event? = nil, createNumericEvent: Bool = false) {
        expected = event
        self.createNumericEvent = createNumericEvent
        let day = event?.start ?? event?.date.flatMap { dayDate($0) } ?? selected
        let start = event?.start ?? calendar().date(bySettingHour: 9, minute: 0, second: 0, of: day) ?? day
        initialStart = start
        _input = State(initialValue: event ?? Event())
        _day = State(initialValue: day)
        _start = State(initialValue: start)
        _end = State(initialValue: event?.end ?? start.addingTimeInterval(3600))
        _timed = State(initialValue: event == nil || event?.start != nil)
        _hasEnd = State(initialValue: event == nil || event?.end != nil)
        _allDay = State(initialValue: event?.endDateExclusive != nil)
        let last = event?.endDateExclusive.flatMap { dayDate($0) }.flatMap { calendar().date(byAdding: .day, value: -1, to: $0) }
        _lastDay = State(initialValue: last ?? day)
    }

    private var usesSync: Bool { model.accountMode && (expected?.sharedID != nil || (expected == nil && !createNumericEvent)) }

    private var value: Event {
        var copy = input
        copy.date = timed && expected?.start == start ? expected?.date : (timed ? dayKey(start) : dayKey(day))
        copy.startAt = timed ? (expected?.start == start ? expected?.startAt : stamp(start)) : nil
        copy.endAt = timed && hasEnd ? (expected?.end == end ? expected?.endAt : stamp(end)) : nil
        copy.endDateExclusive = !timed && allDay ? calendar().date(byAdding: .day, value: 1, to: lastDay).map { dayKey($0) } : nil
        if usesSync {
            copy.zoneId = timed ? (expected?.zoneId ?? TimeZone.current.identifier) : nil
        }
        if !timed || !hasEnd {
            copy.notificationEnabled = expected?.sharedID != nil && expected?.endAt == nil && input.notificationEnabled
        }
        return copy
    }

    private var initialValue: Event {
        if let expected { return expected }
        var initial = Event()
        initial.date = dayKey(initialStart)
        initial.startAt = stamp(initialStart)
        initial.endAt = stamp(initialStart.addingTimeInterval(3600))
        if usesSync { initial.zoneId = TimeZone.current.identifier }
        return initial
    }

    private let initialStart: Date

    private var hasEdits: Bool { value != initialValue }

    var body: some View {
        Form {
            OperationFeedback()
            Section {
                TextField("제목", text: $input.title).accessibilityIdentifier("event-title")
            } footer: {
                if model.accountMode {
                    Text(usesSync ? "계정 공유 일정 · 오프라인 변경은 다시 연결하면 전송됩니다." : "기존 계정 일정 · 후기와 일정별 AI 대화를 사용할 수 있습니다.")
                }
            }
            Section("날짜 및 시간") {
                Toggle("시간 지정", isOn: $timed)
                if timed {
                    DatePicker("시작", selection: $start)
                    Toggle("종료 시간 지정", isOn: $hasEnd)
                    if hasEnd {
                        DatePicker("종료", selection: $end)
                        Toggle("일정 종료 알림", isOn: $input.notificationEnabled)
                        if end <= start { Text("종료 시간은 시작 이후여야 합니다.").foregroundStyle(.red) }
                    }
                } else {
                    DatePicker("날짜", selection: $day, displayedComponents: .date)
                    if usesSync {
                        Toggle("종일", isOn: $allDay)
                        if allDay {
                            DatePicker("마지막 날짜", selection: $lastDay, in: calendar().startOfDay(for: day)...,
                                       displayedComponents: .date)
                        }
                    }
                }
            }
            Picker("분류", selection: $input.category) {
                ForEach(Category.allCases, id: \.self) { Text($0.label).tag($0) }
            }
            TextField("장소", text: Binding(get: { input.location ?? "" }, set: { input.location = $0 }))
            if expected != nil {
                Picker("상태", selection: $input.status) {
                    Text("예정").tag(EventStatus.upcoming)
                    if !usesSync { Text("진행 중").tag(EventStatus.inProgress) }
                    Text("완료").tag(EventStatus.completed)
                    Text("취소됨").tag(EventStatus.canceled)
                }
            }
            Section("일정 메모") {
                TextEditor(text: Binding(get: { input.memo ?? "" }, set: { input.memo = $0 })).frame(minHeight: 100)
            }
        }
        .navigationTitle(expected == nil ? "새 일정" : "일정 수정")
        .navigationBarTitleDisplayMode(.inline)
        .interactiveDismissDisabled(model.busy || hasEdits)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("취소") { if hasEdits { discard = true } else { dismiss() } }.disabled(model.busy) }
            ToolbarItem(placement: .confirmationAction) {
                Button("저장") {
                    conflicts = value.conflicts(in: model.events)
                    if conflicts.isEmpty { save() } else { confirmConflict = true }
                }.disabled(model.busy || input.title.trimmed.isEmpty || (timed && hasEnd && end <= start))
                    .accessibilityIdentifier("event-save")
            }
        }
        .alert("시간이 겹치는 일정이 있습니다", isPresented: $confirmConflict) {
            Button("그대로 저장") { save() }
            Button("돌아가기", role: .cancel) {}
        } message: { Text(conflicts.map { "\($0.title) · \($0.timeLabel)" }.joined(separator: "\n")) }
        .confirmationDialog("작성 내용을 버릴까요?", isPresented: $discard, titleVisibility: .visible) {
            Button("버리기", role: .destructive) { dismiss() }
        }
        .onChange(of: start) { previous, current in
            end = current.addingTimeInterval(max(60, end.timeIntervalSince(previous)))
            day = current
        }
        .onChange(of: day) { _, current in
            if dayKey(lastDay) < dayKey(current) { lastDay = current }
        }
        .onChange(of: timed) { _, enabled in
            if enabled, !calendar().isDate(start, inSameDayAs: day) {
                let clock = calendar().dateComponents([.hour, .minute, .second], from: start)
                start = calendar().date(bySettingHour: clock.hour ?? 9, minute: clock.minute ?? 0,
                                        second: clock.second ?? 0, of: day) ?? day
            }
        }
        .onChange(of: input.notificationEnabled) { _, enabled in
            if enabled { Task { await requestNotificationAccess(model) } }
        }
    }

    private func save() {
        let event = value
        Task { await model.run { try await model.saveEvent(event, expected: expected, createNumericEvent: createNumericEvent); dismiss() } }
    }
}

struct EventDetail: View {
    @EnvironmentObject private var model: DiaryModel
    @Environment(\.dismiss) private var dismiss
    let id: String
    @State private var editing: Event?
    @State private var deletion = false
    @State private var deleting: Event?
    @State private var reminder = false
    @State private var reminderRevision = 0
    @State private var reminderAt = Date.now.addingTimeInterval(3600)

    var body: some View {
        Group {
            if let event = model.events.first(where: { $0.calendarID == id }) {
                List {
                    Section {
                        EventRow(event: event)
                        LabeledContent("날짜", value: event.day)
                        LabeledContent("장소", value: event.location?.trimmed.nonEmpty ?? "미지정")
                        if model.accountMode { LabeledContent("저장 위치", value: event.sharedID == nil ? "기존 계정 일정" : "계정 공유 일정") }
                        if event.routineId != nil { Text("주간 시간표 일정").foregroundStyle(.secondary) }
                    }
                    Section("일정 메모") {
                        Text(event.memo?.trimmed.nonEmpty ?? "메모 없음")
                        if event.status.active {
                            if let date = Notifications.reminder(for: event, namespace: model.namespace) {
                                Text("리마인드 \(date.formatted())").id(reminderRevision)
                                Button("리마인드 해제") { setReminder(nil, event: event) }
                            }
                            Button("메모 리마인드 설정") {
                                reminderAt = Notifications.reminder(for: event, namespace: model.namespace) ?? .now.addingTimeInterval(3600)
                                reminder = true
                            }
                        }
                    }
                    if event.sharedID == nil {
                        Section("기록") {
                            NavigationLink("일정 후기 추가 / 수정") { ReviewEditor(event: event) }
                            NavigationLink("이 일정으로 AI 대화") {
                                ChatView(context: AIContext(type: .review, date: event.day, eventId: event.id))
                            }
                        }
                    }
                    Section {
                        if event.status != .completed { Button("완료로 표시") { update(event, status: .completed) } }
                        if event.status != .canceled { Button("일정 취소") { update(event, status: .canceled) } }
                        Button("삭제", role: .destructive) { deleting = event; deletion = true }
                    }
                }
                .navigationTitle(event.title)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { Button("수정") { editing = event }.disabled(model.busy) }
                .sheet(item: $editing) { original in NavigationStack { EventEditor(selected: .now, event: original) } }
                .sheet(isPresented: $reminder) {
                    NavigationStack {
                        Form { OperationFeedback(); DatePicker("리마인드 시각", selection: $reminderAt, in: Date.now...) }
                            .navigationTitle("메모 리마인드")
                            .toolbar {
                                ToolbarItem(placement: .cancellationAction) { Button("취소") { reminder = false } }
                                ToolbarItem(placement: .confirmationAction) {
                                    Button("저장") { setReminder(reminderAt, event: event) }
                                }
                            }
                    }.presentationDetents([.medium])
                }
                .confirmationDialog("이 일정을 삭제할까요?", isPresented: $deletion, titleVisibility: .visible, presenting: deleting) { original in
                    Button("삭제", role: .destructive) {
                        Task { await model.run { try await model.deleteEvent(original); dismiss() } }
                    }
                }
            } else { ContentUnavailableView("일정을 찾을 수 없습니다", systemImage: "calendar.badge.exclamationmark") }
        }
    }

    private func update(_ event: Event, status: EventStatus) {
        var copy = event
        copy.status = status
        Task { await model.run { try await model.saveEvent(copy, expected: event) } }
    }

    private func setReminder(_ date: Date?, event: Event) {
        Task {
            await model.run {
                if date != nil, try await !Notifications.authorize() {
                    throw AppError("iOS 설정에서 Life Diary 알림을 허용하세요.")
                }
                try Notifications.setReminder(date, for: event, namespace: model.namespace)
                await model.updateNotifications()
                reminderRevision += 1
                reminder = false
            }
        }
    }
}

extension String {
    var nonEmpty: String? { isEmpty ? nil : self }
}

@MainActor func requestNotificationAccess(_ model: DiaryModel) async {
    do {
        if try await !Notifications.authorize() { model.notice = "iOS 설정에서 Life Diary 알림을 허용할 수 있습니다." }
    } catch { model.error = error.localizedDescription }
}
