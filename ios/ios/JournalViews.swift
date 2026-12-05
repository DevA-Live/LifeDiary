import SwiftUI

struct ReviewEditor: View {
    @EnvironmentObject private var model: DiaryModel
    @Environment(\.dismiss) private var dismiss
    let event: Event
    @State private var mood: Mood?
    @State private var memo = ""
    @State private var loaded = false
    @State private var baseline: Review?
    @State private var startChat = false

    var body: some View {
        Form {
            OperationFeedback()
            if loaded {
                Section("기분") { MoodPicker(mood: $mood, optional: false) }
                Section("빠른 메모") { TextEditor(text: $memo).frame(minHeight: 140).accessibilityIdentifier("review-memo") }
                Section {
                    Button("저장") { save(chat: false) }
                    Button("저장하고 AI 대화") { save(chat: true) }
                }.disabled(mood == nil || model.busy || memo.utf16.count > 4000)
            } else if model.busy { ProgressView("후기 불러오는 중") }
            else { Button("다시 불러오기") { Task { await load() } } }
        }
        .navigationTitle("일정 후기")
        .task { if !loaded { await load() } }
        .navigationDestination(isPresented: $startChat) {
            ChatView(context: AIContext(type: .review, date: event.day, eventId: event.id))
        }
    }

    private func load() async {
        await model.run {
            let review = try await model.review(event)
            baseline = review
            mood = review?.mood
            memo = review?.quickMemo ?? ""
            loaded = true
        }
    }

    private func save(chat: Bool) {
        Task {
            await model.run {
                let review = Review(eventId: event.id, mood: mood, quickMemo: memo.trimmed)
                try await model.saveReview(review, for: event, expected: baseline)
                baseline = review
                if chat { startChat = true } else { dismiss() }
            }
        }
    }
}

struct MoodPicker: View {
    @Binding var mood: Mood?
    var optional = true
    var body: some View {
        Picker("감정", selection: $mood) {
            Text(optional ? "기록하지 않음" : "선택하세요").tag(nil as Mood?)
            ForEach(Mood.allCases, id: \.self) { Text($0.label).tag(Optional($0)) }
        }
        .pickerStyle(.segmented)
    }
}

struct DiaryList: View {
    @EnvironmentObject private var model: DiaryModel
    @State private var query = ""
    @State private var date = Date.now
    @State private var compose = false

    private var matches: [Diary] {
        model.diaries.filter {
            query.trimmed.isEmpty || $0.title.localizedCaseInsensitiveContains(query.trimmed) ||
                $0.content.localizedCaseInsensitiveContains(query.trimmed) || $0.date.contains(query.trimmed)
        }.sorted { $0.date > $1.date }
    }

    var body: some View {
        List {
            Section {
                DatePicker("기록할 날짜", selection: $date, displayedComponents: .date)
                Button("선택한 날짜의 일기") { compose = true }
            }
            Section("지난 일기") {
                if matches.isEmpty { ContentUnavailableView(query.isEmpty ? "저장된 일기 없음" : "검색 결과 없음", systemImage: "book") }
                ForEach(matches) { diary in
                    NavigationLink { DiaryDetail(date: diary.date) } label: {
                        VStack(alignment: .leading) {
                            Text(diary.title).font(.headline)
                            Text(diary.date + (diary.mood.map { " · " + $0.label } ?? "")).font(.caption).foregroundStyle(.secondary)
                            Text(diary.content).lineLimit(2).font(.subheadline)
                        }
                    }
                }
            }
        }
        .navigationTitle("일기")
        .searchable(text: $query, prompt: "날짜, 제목 또는 내용")
        .refreshable { await model.run { try await model.refresh() } }
        .navigationDestination(isPresented: $compose) { DiaryEditor(date: dayKey(date)) }
    }
}

struct DiaryDetail: View {
    @EnvironmentObject private var model: DiaryModel
    @Environment(\.dismiss) private var dismiss
    let date: String
    @State private var draft: Diary?
    @State private var deleting = false

    var body: some View {
        List {
            OperationFeedback()
            if let diary = model.diaries.first(where: { $0.date == date }) {
                Section(date) {
                    Text(diary.title).font(.title2.bold())
                    if let mood = diary.mood { Text(mood.label).foregroundStyle(.secondary) }
                    Text(diary.content).textSelection(.enabled)
                }
                Section("이날 일정") {
                    let events = dayDate(date).map { day in model.events.filter { $0.occurs(on: day) } } ?? []
                    if events.isEmpty { Text("일정 없음").foregroundStyle(.secondary) }
                    ForEach(events, id: \.calendarID) { event in
                        NavigationLink { EventDetail(id: event.calendarID) } label: { EventRow(event: event) }
                    }
                }
                Section {
                    NavigationLink("수정") { DiaryEditor(date: date) }
                    NavigationLink("이 일기로 AI 대화") { ChatView(context: AIContext(type: .diary, date: date)) }
                    Button("AI 초안 다시 생성") {
                        Task { await model.run { draft = try await model.draft(AIContext(type: .diary, date: date)) } }
                    }
                    Button("삭제", role: .destructive) { deleting = true }
                }.disabled(model.busy)
                .confirmationDialog("이 일기를 삭제할까요?", isPresented: $deleting, titleVisibility: .visible) {
                    Button("삭제", role: .destructive) { Task { await model.run { try await model.deleteDiary(diary); dismiss() } } }
                }
            } else { ContentUnavailableView("일기를 찾을 수 없습니다", systemImage: "book") }
        }
        .navigationTitle("일기")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $draft) { entry in NavigationStack { DiaryEditor(date: date, draft: entry) } }
        .refreshable { await model.run { try await model.refresh() } }
    }
}

struct DiaryEditor: View {
    @EnvironmentObject private var model: DiaryModel
    @Environment(\.dismiss) private var dismiss
    let date: String
    var draft: Diary?
    @State private var baseline: Diary?
    @State private var title = ""
    @State private var content = ""
    @State private var mood: Mood?
    @State private var generated = false
    @State private var initialized = false
    @State private var confirmDraft = false
    @State private var confirmDelete = false
    @State private var discardDraft = false

    private var dirty: Bool { draft != nil || title != (baseline?.title ?? "") || content != (baseline?.content ?? "") || mood != baseline?.mood || generated != (baseline?.generatedByAi ?? false) }

    var body: some View {
        Form {
            OperationFeedback()
            Section(date) {
                TextField("제목", text: $title).accessibilityIdentifier("diary-title")
                MoodPicker(mood: $mood)
            }
            Section(generated ? "AI 초안 · 확인하고 편집하세요" : "본문") {
                TextEditor(text: $content).frame(minHeight: 225).accessibilityIdentifier("diary-body")
            }
            Section {
                Button("AI 일기 초안 만들기") {
                    if !content.trimmed.isEmpty || !title.trimmed.isEmpty { confirmDraft = true }
                    else { generate() }
                }
                NavigationLink("이 날짜의 일기로 AI 대화") { ChatView(context: AIContext(type: .diary, date: date)) }
                if baseline != nil { Button("일기 삭제", role: .destructive) { confirmDelete = true } }
            }.disabled(model.busy)
        }
        .navigationTitle("일기")
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(dirty)
        .interactiveDismissDisabled(dirty || model.busy)
        .toolbar {
            if dirty || draft != nil {
                ToolbarItem(placement: .topBarLeading) {
                    Button("취소") { discardDraft = true }.disabled(model.busy)
                }
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button("저장") { save() }
                    .disabled(!initialized || model.busy || title.trimmed.isEmpty || content.trimmed.isEmpty)
            }
        }
        .onAppear {
            guard !initialized else { return }
            baseline = model.diaries.first { $0.date == date }
            if let value = draft ?? baseline { show(value) }
            initialized = true
        }
        .confirmationDialog("현재 편집 내용을 AI 초안으로 바꿀까요?", isPresented: $confirmDraft, titleVisibility: .visible) {
            Button("초안 만들기") { generate() }
        }
        .confirmationDialog("편집 내용을 버릴까요?", isPresented: $discardDraft, titleVisibility: .visible) {
            Button("버리기", role: .destructive) { dismiss() }
        }
        .confirmationDialog("이 일기를 삭제할까요?", isPresented: $confirmDelete, titleVisibility: .visible) {
            Button("삭제", role: .destructive) {
                guard let baseline else { return }
                Task { await model.run { try await model.deleteDiary(baseline); dismiss() } }
            }
        }
    }

    private func show(_ diary: Diary) {
        title = diary.title
        content = diary.content
        mood = diary.mood
        generated = diary.generatedByAi
    }

    private func generate() {
        Task { await model.run { show(try await model.draft(AIContext(type: .diary, date: date))) } }
    }

    private func save() {
        let diary = Diary(date: date, title: title.trimmed, content: content.trimmed, mood: mood, generatedByAi: generated)
        Task { await model.run { try await model.saveDiary(diary, expected: baseline); dismiss() } }
    }
}

struct HistoryView: View {
    @EnvironmentObject private var model: DiaryModel

    var body: some View {
        List {
            if model.conversations.isEmpty { ContentUnavailableView("지난 AI 대화 없음", systemImage: "bubble.left.and.bubble.right") }
            ForEach(model.conversations) { entry in
                NavigationLink { ChatView(context: entry.context, id: entry.id) } label: {
                    VStack(alignment: .leading) {
                        Text(entry.contextType.label)
                        Text(entry.date).font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
        }
        .navigationTitle("지난 AI 대화")
        .toolbar {
            NavigationLink {
                ChatView(context: AIContext(type: .general, date: dayKey(.now)))
            } label: { Image(systemName: "plus.bubble").accessibilityLabel("새 대화") }
        }
        .refreshable { await model.run { try await model.refresh() } }
    }
}

extension ContextKind {
    var label: String {
        switch self {
        case .calendar: "캘린더"
        case .review: "일정 후기"
        case .diary: "일기"
        case .general: "일반"
        }
    }
}

struct ChatView: View {
    @EnvironmentObject private var model: DiaryModel
    @Environment(\.dismiss) private var dismiss
    let context: AIContext
    var id: Int64? = nil
    @State private var chat: Chat?
    @State private var text = ""
    @State private var pending: Proposal?
    @State private var confirm = false
    @State private var discard = false
    @State private var draft: Diary?
    @State private var sending = false
    @State private var hiddenProposals: Set<Int64> = []

    var body: some View {
        List {
            OperationFeedback()
            Section("\(context.type.label) · \(context.date)") {
                if let chat {
                    ForEach(chat.messages) { message in
                        VStack(alignment: .leading, spacing: 4) {
                            Text(message.role == "user" ? "나" : "AI").font(.caption).foregroundStyle(.secondary)
                            Text(message.content).textSelection(.enabled)
                        }
                    }
                    ForEach(chat.proposals.filter { $0.state == "PENDING" && !hiddenProposals.contains($0.id) }) { proposal in
                        VStack(alignment: .leading, spacing: 8) {
                            Text(proposalLabel(proposal)).font(.headline)
                            if let input = proposal.input {
                                Text(input.title)
                                Text(proposalTime(input)).font(.caption)
                                if let place = input.location?.nonEmpty { Text(place).font(.caption) }
                                if let memo = input.memo?.nonEmpty { Text(memo).font(.caption) }
                            }
                            HStack {
                                Button("적용 확인") { pending = proposal; confirm = true }.buttonStyle(.borderedProminent)
                                Button("거절") { resolve(proposal, apply: false) }.buttonStyle(.bordered)
                            }.disabled(model.busy || !text.trimmed.isEmpty)
                        }.padding(.vertical, 4)
                    }
                } else if id != nil {
                    if model.busy { ProgressView("대화 불러오는 중") }
                    else { Button("대화 다시 불러오기") { Task { await load() } } }
                } else { Text("이 맥락에서 나누고 싶은 이야기를 입력하세요.").foregroundStyle(.secondary) }
            }
            Section {
                if sending { ProgressView("AI 응답을 기다리는 중") }
                TextField("메시지", text: $text, axis: .vertical).lineLimit(2...6).disabled(sending)
                    .accessibilityIdentifier("chat-message")
                if text.utf16.count > 4000 { Text("메시지는 4,000자까지 전송할 수 있습니다.").foregroundStyle(.red) }
                Button("전송", action: send)
                    .disabled(model.busy || text.trimmed.isEmpty || text.utf16.count > 4000 || (id != nil && chat == nil))
                Button("AI 일기 초안") {
                    Task { await model.run { draft = try await model.draft(context, chatID: chat?.conversation.id) } }
                }.disabled(model.busy || !text.trimmed.isEmpty)
            }
        }
        .navigationTitle("AI 대화")
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(!text.trimmed.isEmpty || sending)
        .toolbar {
            if !text.trimmed.isEmpty {
                ToolbarItem(placement: .topBarLeading) { Button("뒤로") { discard = true }.disabled(sending) }
            }
        }
        .task { if id != nil && chat == nil { await load() } }
        .sheet(item: $draft) { entry in NavigationStack { DiaryEditor(date: entry.date, draft: entry) } }
        .confirmationDialog("미전송 메시지를 버릴까요?", isPresented: $discard, titleVisibility: .visible) {
            Button("버리기", role: .destructive) { dismiss() }
            Button("계속 작성", role: .cancel) {}
        }
        .confirmationDialog("일정에 이 변경을 적용할까요?", isPresented: $confirm, titleVisibility: .visible) {
            Button("적용", role: pending?.action == "DELETE" ? .destructive : nil) {
                if let pending { resolve(pending, apply: true) }
            }
        }
    }

    private func load() async {
        guard let id else { return }
        await model.run { chat = try await model.chat(id) }
    }

    private func send() {
        Task {
            await model.run {
                sending = true
                defer { sending = false }
                if let chat { hiddenProposals.formUnion(chat.proposals.filter { $0.state == "PENDING" }.map(\.id)) }
                chat = try await model.sendMessage(text, context: chat?.conversation.context ?? context, existing: chat)
                text = ""
            }
        }
    }

    private func resolve(_ proposal: Proposal, apply: Bool) {
        guard let chat else { return }
        Task { await model.run { self.chat = try await model.confirm(proposal, in: chat, apply: apply) } }
    }

    private func proposalLabel(_ proposal: Proposal) -> String {
        switch proposal.action {
        case "CREATE": "일정 추가 제안"
        case "UPDATE": "일정 수정 제안"
        case "DELETE": "일정 삭제 제안"
        default: "일정 변경 제안"
        }
    }

    private func proposalTime(_ input: EventInput) -> String {
        Event(startAt: input.startAt, endAt: input.endAt, date: input.date).day + " · " +
            Event(startAt: input.startAt, endAt: input.endAt, date: input.date).timeLabel
    }
}
