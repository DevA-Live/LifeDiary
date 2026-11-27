import SwiftUI

private let weekdays = ["월", "화", "수", "목", "금", "토", "일"]

func minuteLabel(_ minute: Int) -> String {
    (minute >= 1440 ? "다음날 " : "") + String(format: "%02d:%02d", (minute % 1440) / 60, minute % 60)
}

struct TimetableView: View {
    @EnvironmentObject private var model: DiaryModel
    @AppStorage("showExpiredRoutines") private var showExpired = false
    @State private var editor: Selection?
    @State private var grid = true

    private struct Selection: Identifiable {
        let id = UUID()
        let routine: Routine
    }

    private var routines: [Routine] {
        model.routines.filter { showExpired || $0.endsOn >= dayKey(.now) }
    }

    var body: some View {
        VStack(spacing: 0) {
            Picker("시간표 보기", selection: $grid) {
                Text("주간").tag(true)
                Text("목록").tag(false)
            }.pickerStyle(.segmented).padding(.horizontal).padding(.vertical, 6)
            if grid {
                TimetableGrid(routines: routines, canEdit: !model.busy) { editor = Selection(routine: $0) }
            } else { list }
        }
        .navigationTitle("주간 시간표")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Menu {
                    Toggle("종료된 시간표 포함", isOn: $showExpired)
                    Button("새로고침") { Task { await model.run { try await model.refresh() } } }
                } label: { Image(systemName: "ellipsis.circle").accessibilityLabel("시간표 메뉴") }
                Button { editor = Selection(routine: Routine()) } label: { Image(systemName: "plus").accessibilityLabel("반복 일정 추가") }
                    .disabled(model.busy)
            }
        }
        .sheet(item: $editor) { item in
            NavigationStack { RoutineEditor(routine: item.routine) }
        }
    }

    private var list: some View {
        List {
            OperationFeedback()
            if routines.isEmpty {
                ContentUnavailableView("시간표 없음", systemImage: "tablecells", description: Text("요일마다 반복할 일정을 등록하세요."))
            } else {
                ForEach(Array(weekdays.enumerated()), id: \.offset) { day, name in
                    Section(name) {
                        let entries = routines.flatMap { routine in routine.slots.filter { $0.day == day }.map { (routine, $0) } }
                            .sorted { $0.1.startMinute < $1.1.startMinute }
                        if entries.isEmpty { Text("일정 없음").foregroundStyle(.secondary) }
                        ForEach(Array(entries.enumerated()), id: \.offset) { _, entry in
                            Button { editor = Selection(routine: entry.0) } label: {
                                HStack {
                                    Text(entry.0.title)
                                    Spacer()
                                    Text("\(minuteLabel(entry.1.startMinute)) – \(minuteLabel(entry.1.endMinute))")
                                        .font(.caption).foregroundStyle(.secondary)
                                }
                            }.disabled(model.busy)
                        }
                    }
                }
            }
        }
        .refreshable { await model.run { try await model.refresh() } }
    }
}

struct RoutineEditor: View {
    @EnvironmentObject private var model: DiaryModel
    @Environment(\.dismiss) private var dismiss
    @State private var input: Routine
    @State private var slots: [Slot]
    @State private var first: Date
    @State private var last: Date
    @State private var deleting = false

    init(routine: Routine) {
        _input = State(initialValue: routine)
        _slots = State(initialValue: routine.slots)
        _first = State(initialValue: dayDate(routine.startsOn) ?? .now)
        _last = State(initialValue: dayDate(routine.endsOn) ?? .now)
    }

    var body: some View {
        Form {
            OperationFeedback()
            TextField("이름", text: $input.title)
            Section("반복 기간") {
                DatePicker("시작일", selection: $first, displayedComponents: .date)
                DatePicker("종료일", selection: $last, displayedComponents: .date)
                Text(input.zoneId).font(.caption).foregroundStyle(.secondary)
            }
            Section("요일별 시간") {
                ForEach(slots.indices, id: \.self) { index in
                    VStack(alignment: .leading) {
                        Picker("요일", selection: $slots[index].day) {
                            ForEach(weekdays.indices, id: \.self) { Text(weekdays[$0]).tag($0) }
                        }
                        DatePicker("시작", selection: clock(index, end: false), displayedComponents: .hourAndMinute)
                        DatePicker("종료", selection: clock(index, end: true), displayedComponents: .hourAndMinute)
                        Toggle("다음날 종료", isOn: Binding(get: { slots[index].endMinute >= 1440 }, set: {
                            slots[index].endMinute = slots[index].endMinute % 1440 + ($0 ? 1440 : 0)
                        }))
                    }
                }.onDelete { slots.remove(atOffsets: $0) }
                Button("시간 추가") { slots.append(Slot(day: 0, startMinute: 540, endMinute: 600)) }
                if model.accountMode { Text("계정 서버에서는 모든 요일에 같은 시작·종료 시간을 사용합니다.").font(.footnote).foregroundStyle(.secondary) }
            }
            Picker("분류", selection: $input.category) {
                ForEach(Category.allCases, id: \.self) { Text($0.label).tag($0) }
            }
            TextField("장소", text: Binding(get: { input.location ?? "" }, set: { input.location = $0 }))
            TextField("메모", text: Binding(get: { input.memo ?? "" }, set: { input.memo = $0 }), axis: .vertical)
            Toggle("일정 종료 알림", isOn: $input.notificationEnabled)
            if input.id != nil { Button("반복 일정 삭제", role: .destructive) { deleting = true } }
        }
        .navigationTitle(input.id == nil ? "반복 일정 추가" : "반복 일정 수정")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) { Button("저장", action: save).disabled(model.busy || slots.isEmpty) }
            ToolbarItem(placement: .cancellationAction) { Button("취소") { dismiss() }.disabled(model.busy) }
        }
        .confirmationDialog("반복 일정을 삭제할까요?", isPresented: $deleting, titleVisibility: .visible) {
            Button("삭제", role: .destructive) { Task { await model.run { try await model.deleteRoutine(input); dismiss() } } }
        }
        .onChange(of: input.notificationEnabled) { _, enabled in
            if enabled { Task { await requestNotificationAccess(model) } }
        }
    }

    private func clock(_ index: Int, end: Bool) -> Binding<Date> {
        Binding {
            let minute = (end ? slots[index].endMinute : slots[index].startMinute) % 1440
            return calendar().date(bySettingHour: minute / 60, minute: minute % 60, second: 0, of: .now) ?? .now
        } set: { date in
            guard slots.indices.contains(index) else { return }
            let cal = calendar()
            let minute = cal.component(.hour, from: date) * 60 + cal.component(.minute, from: date)
            if end { slots[index].endMinute = (slots[index].endMinute >= 1440 ? 1440 : 0) + minute }
            else { slots[index].startMinute = minute }
        }
    }

    private func save() {
        var routine = input
        routine.title = input.title.trimmed
        routine.startsOn = dayKey(first)
        routine.endsOn = dayKey(last)
        routine.times = Array(Set(slots)).sorted { ($0.day, $0.startMinute) < ($1.day, $1.startMinute) }
        Task { await model.run { try await model.saveRoutine(routine); dismiss() } }
    }
}
