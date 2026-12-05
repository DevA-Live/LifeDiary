import SwiftUI

struct ContentView: View {
    @EnvironmentObject private var model: DiaryModel
    @Environment(\.scenePhase) private var phase
    @State private var tab = 0
    @State private var activeNotification: NotificationRoute?
    @State private var feedback: String?
    @State private var showingFeedback = false

    var body: some View {
        Group {
            if !model.loaded {
                VStack(spacing: 20) {
                    if model.busy { ProgressView("Life Diary 열기") }
                    else { Button("다시 열기") { Task { await initialize() } }.buttonStyle(.borderedProminent) }
                }
            } else if model.needsLogin {
                NavigationStack { SignInView() }
            } else {
                TabView(selection: $tab) {
                    NavigationStack { CalendarView() }
                        .tabItem { Label("캘린더", systemImage: "calendar") }.tag(0)
                    NavigationStack { DiaryList() }
                        .tabItem { Label("일기", systemImage: "book.closed") }.tag(1)
                    NavigationStack { HistoryView() }
                        .tabItem { Label("대화", systemImage: "bubble.left.and.bubble.right") }.tag(2)
                    if let store = model.scheduleStore {
                        NavigationStack { SharedSchedulesView(store: store) }
                            .tabItem { Label("동기화", systemImage: "arrow.triangle.2.circlepath") }.tag(4)
                    }
                    NavigationStack { SettingsView() }
                        .tabItem { Label("설정", systemImage: "gearshape") }.tag(3)
                }
                .id(model.namespace)
            }
        }
        .task { if !model.loaded { await initialize() } }
        .onChange(of: phase) { _, phase in
            if phase == .active, model.loaded, !model.needsLogin {
                Task { await model.run { try await model.refresh() }; routeNotification() }
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: .lifeDiaryNotification)) { _ in routeNotification() }
        .onChange(of: model.account?.id) { _, _ in tab = 0; activeNotification = nil }
        .onChange(of: model.busy) { _, busy in if !busy { routeNotification() } }
        .sheet(item: $activeNotification) { item in
            NavigationStack {
                if let event = model.events.first(where: { $0.calendarID == item.id }) {
                    if item.isReview && event.sharedID == nil { ReviewEditor(event: event) }
                    else { EventDetail(id: item.id) }
                } else { ContentUnavailableView("일정을 찾을 수 없습니다", systemImage: "calendar.badge.exclamationmark") }
            }
        }
        .onChange(of: model.error ?? model.notice) { _, message in
            if let message { feedback = message; showingFeedback = true }
        }
        .alert("Life Diary", isPresented: $showingFeedback) {
            Button("확인", role: .cancel) {
                let shown = feedback
                Task { @MainActor in
                    if model.error == shown { model.error = nil }
                    if model.notice == shown { model.notice = nil }
                }
            }
        } message: { Text(feedback ?? "") }
    }

    private func initialize() async {
        await model.run {
            try await model.start()
            if !model.needsLogin { try await model.refresh() }
        }
        routeNotification()
    }

    private func routeNotification() {
        guard model.loaded, !model.busy, !model.needsLogin, let route = NotificationDelegate.route else { return }
        NotificationDelegate.route = nil
        guard route.namespace == model.namespace else { return }
        tab = 0
        activeNotification = route
    }
}

private enum CalendarMode: String, CaseIterable { case month = "월", week = "주", day = "일" }

private enum CalendarDestination: Hashable { case timetable, chat(String) }

struct CalendarView: View {
    @EnvironmentObject private var model: DiaryModel
    @State private var selected = Date.now
    @State private var mode = CalendarMode.month
    @AppStorage("showRoutines") private var showRoutines = true
    @State private var newEvent = false
    @State private var createNumericEvent = false
    @State private var destination: CalendarDestination?
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 2), count: 7)

    private var visible: [Event] { model.events.filter { showRoutines || $0.routineId == nil } }
    private var events: [Event] {
        visible.filter { $0.occurs(on: selected) }.sorted { ($0.start ?? .distantPast, $0.calendarID) < ($1.start ?? .distantPast, $1.calendarID) }
    }
    private var days: [Date] {
        let cal = calendar()
        if mode == .day { return [selected] }
        if mode == .week, let week = cal.dateInterval(of: .weekOfYear, for: selected) {
            return (0..<7).compactMap { cal.date(byAdding: .day, value: $0, to: week.start) }
        }
        guard let month = cal.dateInterval(of: .month, for: selected),
              let start = cal.dateInterval(of: .weekOfYear, for: month.start)?.start,
              let end = cal.dateInterval(of: .weekOfYear, for: month.end.addingTimeInterval(-1))?.end,
              let count = cal.dateComponents([.day], from: start, to: end).day else { return [] }
        return (0..<count).compactMap { cal.date(byAdding: .day, value: $0, to: start) }
    }

    var body: some View {
        List {
            OperationFeedback(showsProgress: false)
            if let store = model.scheduleStore { SharedCalendarStatus(store: store) }
            Section {
                Picker("캘린더 보기", selection: $mode) {
                    ForEach(CalendarMode.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                HStack {
                    Button { move(-1) } label: { Image(systemName: "chevron.left") }.accessibilityLabel("이전")
                    Spacer()
                    Text(selected.formatted(periodFormat))
                        .font(.headline)
                    Spacer()
                    Button { move(1) } label: { Image(systemName: "chevron.right") }.accessibilityLabel("다음")
                }.buttonStyle(.borderless)
                if mode != .day { grid }
            }
            Section(dayKey(selected)) {
                if events.isEmpty {
                    Label("선택한 날짜에 일정이 없습니다.", systemImage: "calendar")
                        .foregroundStyle(.secondary).font(.subheadline)
                }
                ForEach(events, id: \.calendarID) { event in
                    NavigationLink { EventDetail(id: event.calendarID) } label: { EventRow(event: event) }
                }
            }
        }
        .overlay(alignment: .top) {
            if model.busy {
                ProgressView().controlSize(.small).padding(8)
                    .background(.regularMaterial, in: Capsule()).allowsHitTesting(false)
                    .accessibilityLabel("일정 처리 중")
            }
        }
        .navigationTitle("캘린더")
        .toolbar {
            ToolbarItem(placement: .topBarLeading) { Button("오늘") { selected = .now } }
            ToolbarItemGroup(placement: .topBarTrailing) {
                Menu {
                    if model.account != nil {
                        Button("기존 계정 일정 추가") { createNumericEvent = true; newEvent = true }
                    }
                    Button("시간표") { destination = .timetable }
                    Button("선택한 날짜로 AI 대화") { destination = .chat(dayKey(selected)) }
                    Toggle("시간표 일정 표시", isOn: $showRoutines)
                    Button("새로고침") { Task { await model.run { try await model.refresh() } } }
                } label: { Image(systemName: "ellipsis.circle").accessibilityLabel("캘린더 메뉴") }
                .accessibilityIdentifier("calendar-menu")
                Button { createNumericEvent = false; newEvent = true } label: {
                    Image(systemName: "plus").accessibilityLabel("일정 추가")
                }
            }
        }
        .refreshable { await model.run { try await model.refresh() } }
        .sheet(isPresented: $newEvent) {
            NavigationStack { EventEditor(selected: selected, createNumericEvent: createNumericEvent) }
        }
        .navigationDestination(item: $destination) { item in
            switch item {
            case .timetable: TimetableView()
            case .chat(let date): ChatView(context: AIContext(type: .calendar, date: date))
            }
        }

    }

    private var grid: some View {
        LazyVGrid(columns: columns, spacing: 4) {
            ForEach(["월", "화", "수", "목", "금", "토", "일"], id: \.self) { Text($0).font(.caption).foregroundStyle(.secondary) }
            ForEach(days, id: \.self) { day in
                let picked = calendar().isDate(day, inSameDayAs: selected)
                let entries = visible.filter { $0.occurs(on: day) }
                Button { selected = day } label: {
                    VStack(spacing: 3) {
                        Text(day.formatted(.dateTime.day())).fontWeight(calendar().isDateInToday(day) ? .bold : .regular)
                        HStack(spacing: 3) {
                            ForEach(entries.prefix(3), id: \.calendarID) { event in Circle().fill(event.category.tint).frame(width: 4, height: 4) }
                        }.frame(height: 5)
                    }
                    .frame(maxWidth: .infinity, minHeight: 39)
                    .background(picked ? Color.accentColor.opacity(0.18) : .clear, in: RoundedRectangle(cornerRadius: 8))
                    .foregroundStyle(calendar().isDate(day, equalTo: selected, toGranularity: .month) ? .primary : .secondary)
                }
                .buttonStyle(.borderless)
                .accessibilityLabel("\(dayKey(day)), 일정 \(entries.count)개")
                .accessibilityAddTraits(picked ? .isSelected : [])
            }
        }
        .gesture(DragGesture(minimumDistance: 35).onEnded { drag in
            if abs(drag.translation.width) > abs(drag.translation.height) * 2 { move(drag.translation.width < 0 ? 1 : -1) }
        })
    }

    private var periodFormat: Date.FormatStyle {
        let style = Date.FormatStyle.dateTime.year().month(.wide).locale(Locale(identifier: "ko_KR"))
        return mode == .month ? style : style.day()
    }

    private func move(_ direction: Int) {
        let unit: Calendar.Component = mode == .month ? .month : mode == .week ? .weekOfYear : .day
        selected = calendar().date(byAdding: unit, value: direction, to: selected) ?? selected
    }
}

private struct SharedCalendarStatus: View {
    @ObservedObject var store: SharedScheduleStore

    var body: some View {
        if !store.state.outbox.isEmpty {
            NavigationLink {
                SharedSchedulesView(store: store)
            } label: {
                if store.state.conflicts.isEmpty {
                    Label("전송 대기 중인 변경 \(store.state.outbox.count)개", systemImage: "arrow.triangle.2.circlepath")
                } else {
                    Label("일정 충돌 \(store.state.conflicts.count)개", systemImage: "exclamationmark.triangle")
                }
            }
        }
    }
}

extension Category {
    var tint: Color {
        switch self {
        case .school: .blue
        case .work: .indigo
        case .appointment: .orange
        case .exercise: .green
        case .personal: .pink
        case .other: .gray
        }
    }
}

struct EventRow: View {
    let event: Event
    var body: some View {
        HStack {
            RoundedRectangle(cornerRadius: 2).fill(event.category.tint).frame(width: 4)
            VStack(alignment: .leading, spacing: 4) {
                Text(event.title).font(.headline)
                Text(event.timeLabel).font(.subheadline)
                Text("\(event.category.label) · \(event.statusLabel)").font(.caption).foregroundStyle(.secondary)
            }
        }.padding(.vertical, 4)
    }
}

struct OperationFeedback: View {
    @EnvironmentObject private var model: DiaryModel
    var showsProgress = true

    var body: some View {
        if model.busy && showsProgress { ProgressView() }
        if let error = model.error {
            HStack {
                Text(error).font(.footnote).foregroundStyle(.red).accessibilityIdentifier("operation-error")
                Spacer()
                Button { model.error = nil } label: { Image(systemName: "xmark.circle") }
                    .buttonStyle(.borderless).accessibilityLabel("오류 닫기")
            }
        }
    }
}
