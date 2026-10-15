package com.lifediary.app

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.gson.Gson
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun JournalScreen(model: JournalViewModel, events: List<Schedule>, close: () -> Unit, changed: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val context=LocalContext.current
    var leaveConfirm by remember {mutableStateOf(false)}
    var deleteConfirm by remember {mutableStateOf(false)}
    var regenerateConfirm by remember {mutableStateOf(false)}
    var dirty by rememberSaveable(state.page,state.revision) {mutableStateOf(false)}
    var confirmProposal by remember {mutableStateOf<Proposal?>(null)}
    LaunchedEffect(state.notice) { if(state.notice=="감정과 메모를 저장했습니다.") dirty=false }
    fun leave() {if(!state.busy) {if(dirty) leaveConfirm=true else close()}}
    BackHandler {leave()}
    val event=events.find{it.id==state.context.eventId}
    Scaffold(topBar={TopAppBar(title={Text(when(state.page) {
        "review"->"일정 후기";"chat"->"AI와 대화";"history"->"지난 대화";"edit"->"일기 미리보기 / 수정";"detail"->"일기";else->"Diary"
    })},navigationIcon={TextButton(onClick=::leave,enabled=!state.busy){Text("달력")}})}) {padding->
        Column(Modifier.padding(padding).fillMaxSize().padding(horizontal=16.dp)) {
            if(state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let {Text(it,color=MaterialTheme.colorScheme.error,modifier=Modifier.testTag("journalError"))}
            state.notice?.let {Text(it,color=MaterialTheme.colorScheme.primary)}
            when(state.page) {
                "review" -> {
                    var moodName by rememberSaveable(state.review?.id) {mutableStateOf(state.review?.mood?.name ?: "")}
                    var memo by rememberSaveable(state.review?.id) {mutableStateOf(state.review?.quickMemo.orEmpty())}
                    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text(event?.title ?: "일정 기록",style=MaterialTheme.typography.headlineSmall)
                        Text(event?.timeLabel() ?: state.context.date)
                        Text("이 일정은 어땠나요? 나중에도 추가하거나 수정할 수 있어요.")
                        MoodChoices(moodName, !state.busy) {moodName=it;dirty=true}
                        OutlinedTextField(memo,{memo=it;dirty=true},label={Text("일정 후기 · 실제 경험을 기록하세요")},minLines=4,
                            enabled=!state.busy,modifier=Modifier.fillMaxWidth().testTag("quickMemo"))
                        Text("${memo.length}/4000",style=MaterialTheme.typography.labelSmall)
                        Button(onClick={model.saveReview(Mood.valueOf(moodName),memo,false)},
                            enabled=!state.busy&&moodName.isNotEmpty()&&memo.length<=4000,modifier=Modifier.testTag("saveReview")) {Text("저장")}
                        OutlinedButton(onClick={model.saveReview(Mood.valueOf(moodName),memo,true)},
                            enabled=!state.busy&&moodName.isNotEmpty()&&memo.length<=4000,modifier=Modifier.testTag("reviewChat")) {Text("저장하고 AI와 대화")}
                        if(state.error!=null) TextButton(onClick=model::loadReview,enabled=!state.busy&&!dirty){Text("기록 다시 불러오기")}
                        Text("AI를 사용하지 않아도 기록은 저장됩니다.",style=MaterialTheme.typography.bodySmall)
                    }
                }
                "chat" -> {
                    Text("${state.context.date} · "+when(state.context.type) {"EVENT_REVIEW"->event?.title ?: "일정 회고";"CALENDAR"->"선택 날짜와 주변 일정";"DIARY"->"일기";else->"일상"})
                    Text("PC에서 실행하는 로컬 AI · 응답에 시간이 걸릴 수 있어요",style=MaterialTheme.typography.bodySmall)
                    val scroll=rememberLazyListState()
                    val chat=state.chat
                    LaunchedEffect(chat?.messages?.size,chat?.proposals?.size) {
                        withFrameNanos {}
                        val count=chat?.let{it.messages.size+it.proposals.size} ?: 1
                        if(count>0) scroll.animateScrollToItem(count-1)
                    }
                    LazyColumn(Modifier.weight(1f).testTag("chatList"),state=scroll,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(chat==null) item {Text(if(state.context.type=="EVENT_REVIEW") "감정과 메모를 바탕으로 이야기를 이어갈 수 있어요." else "현재 화면의 기록을 바탕으로 질문해 보세요.")}
                        items(chat?.messages.orEmpty(),key={it.id}) {message->
                            Card(Modifier.fillMaxWidth()) {Column(Modifier.padding(12.dp)) {
                                Text(if(message.role=="user") "나" else "Life Diary",style=MaterialTheme.typography.labelMedium)
                                Text(message.content)
                            }}
                        }
                        items(chat?.proposals.orEmpty(),key={"proposal-${it.id}"}) {proposal->
                            Card(Modifier.fillMaxWidth()) {Column(Modifier.padding(12.dp)) {
                                Text("일정 "+when(proposal.action) {"CREATE"->"추가 제안";"UPDATE"->"수정 제안";else->"삭제 제안"})
                                Text(proposalSummary(proposal))
                                if(proposal.state=="PENDING") Row {
                                    TextButton(onClick={confirmProposal=proposal},enabled=!state.busy,modifier=Modifier.testTag("acceptProposal")){Text("변경 내용 확인")}
                                    TextButton(onClick={model.confirm(proposal,false,changed)},enabled=!state.busy){Text("거절")}
                                } else Text(when(proposal.state) {"APPLIED"->"반영 완료";"SUPERSEDED"->"이전 대화의 제안 · 새 메시지로 무효화됨";else->"거절한 제안"})
                            }}
                        }
                    }
                    var message by rememberSaveable(state.chat?.conversation?.id ?: 0L) {mutableStateOf("")}
                    OutlinedTextField(message,{message=it;dirty=it.isNotEmpty()},enabled=!state.busy,label={Text("메시지")},
                        modifier=Modifier.fillMaxWidth().testTag("chatInput"),maxLines=4)
                    Row {
                        Button(onClick={model.send(message){message="";dirty=false}},enabled=!state.busy&&message.isNotBlank()&&message.length<=4000,modifier=Modifier.testTag("sendChat")){Text("전송")}
                        TextButton(onClick=model::generate,enabled=!state.busy&&message.isEmpty(),modifier=Modifier.testTag("generateDiary")){Text("이날 일기 초안 만들기")}
                    }
                    if(message.isNotEmpty()) Text(if(message.length>4000) "메시지는 4,000자까지 입력할 수 있어요." else "초안을 만들려면 작성 중인 메시지를 먼저 전송하거나 지워 주세요.",style=MaterialTheme.typography.bodySmall)
                }
                "list" -> {
                    var query by rememberSaveable {mutableStateOf("")}
                    OutlinedTextField(query,{query=it},label={Text("제목·본문·날짜 검색")},modifier=Modifier.fillMaxWidth())
                    Row {
                        TextButton(onClick={
                            val date=LocalDate.parse(state.context.date)
                            DatePickerDialog(context,{_,y,m,d->model.newDiary(LocalDate.of(y,m+1,d).toString())},date.year,date.monthValue-1,date.dayOfMonth).show()
                        },enabled=!state.busy){Text("날짜 선택 / 작성")}
                        TextButton(onClick={model.newDiary(state.context.date)},enabled=!state.busy,modifier=Modifier.testTag("newDiary")){Text("선택일 작성")}
                        TextButton(onClick=model::loadDiaries,enabled=!state.busy){Text("새로고침")}
                    }
                    LazyColumn(Modifier.weight(1f)) {
                        val filtered=state.diaries.filter{it.title.contains(query,true)||it.content.contains(query,true)||it.date.contains(query)}
                        if(filtered.isEmpty()) item{Text("저장한 일기가 없습니다. 직접 쓰거나 AI 초안을 만들어 보세요.")}
                        items(filtered,key={it.date}) {entry->
                            Card(onClick={model.openDiary(entry)},modifier=Modifier.fillMaxWidth().padding(vertical=6.dp).testTag("diary-${entry.date}")) {
                                Column(Modifier.padding(16.dp)) {Text(entry.date);Text(entry.title,style=MaterialTheme.typography.titleMedium);Text(entry.content.take(90))}
                            }
                        }
                    }
                }
                "history" -> LazyColumn {
                    items(state.conversations,key={it.id}) {c->
                        TextButton(onClick={model.openConversation(c.id)},enabled=!state.busy) {Text("${c.date} · ${c.contextType} · #${c.id}")}
                    }
                    if(state.conversations.isEmpty()) item{Text("저장된 대화가 없습니다.")}
                }
                "detail" -> state.draft?.let {entry->
                    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text(entry.date);Text(entry.title,style=MaterialTheme.typography.headlineSmall)
                        entry.mood?.let{Text(it.label)};Text(entry.content,modifier=Modifier.testTag("diaryContent"))
                        Text("이날 일정",style=MaterialTheme.typography.titleMedium)
                        events.filter{it.occursOn(LocalDate.parse(entry.date))}.forEach{Text("• ${it.title} · ${it.timeLabel()}")}
                        Row {
                            TextButton(onClick=model::editDiary,enabled=!state.busy){Text("수정")}
                            TextButton(onClick=model::diaryChat,enabled=!state.busy){Text("AI 대화")}
                            TextButton(onClick=model::generate,enabled=!state.busy){Text("다시 생성")}
                        }
                        TextButton(onClick={deleteConfirm=true},enabled=!state.busy,modifier=Modifier.testTag("deleteDiary")){Text("삭제")}
                        TextButton(onClick=model::backToList,enabled=!state.busy){Text("일기 목록")}
                    }
                }
                "edit" -> state.draft?.let {entry->
                    var title by rememberSaveable(state.revision){mutableStateOf(entry.title)}
                    var content by rememberSaveable(state.revision){mutableStateOf(entry.content)}
                    var mood by rememberSaveable(state.revision){mutableStateOf(entry.mood?.name ?: "")}
                    LaunchedEffect(state.revision){dirty=true}
                    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text("${entry.date} · 저장을 눌러야 일기에 반영됩니다.")
                        if(entry.id!=null) Text("저장하면 이날의 기존 일기가 수정됩니다.")
                        if(entry.generatedByAi) Text("AI가 쓴 내용은 사실과 다를 수 있어요. 확인하고 수정해 주세요.")
                        OutlinedTextField(title,{title=it;dirty=true},enabled=!state.busy,label={Text("제목")},modifier=Modifier.fillMaxWidth().testTag("diaryTitle"))
                        MoodChoices(mood,!state.busy){mood=it;dirty=true}
                        OutlinedTextField(content,{content=it;dirty=true},label={Text("일기 본문")},minLines=8,enabled=!state.busy,modifier=Modifier.fillMaxWidth().testTag("diaryEditor"))
                        Button(onClick={model.saveDiary(title,content,Mood.entries.find{it.name==mood})},
                            enabled=!state.busy&&title.isNotBlank()&&title.length<=200&&content.isNotBlank()&&content.length<=12000,
                            modifier=Modifier.testTag("saveDiary")){Text("확인 후 저장")}
                        TextButton(onClick={regenerateConfirm=true},enabled=!state.busy){Text("다시 생성")}
                        if(dirty) TextButton(onClick={leaveConfirm=true},enabled=!state.busy){Text("초안 취소")}
                    }
                }
            }
        }
    }
    if(leaveConfirm) AlertDialog(onDismissRequest={leaveConfirm=false},title={Text("작성 내용을 버릴까요?")},
        text={Text("저장하지 않은 내용은 사라집니다.")},
        confirmButton={TextButton(onClick={leaveConfirm=false;close()}){Text("버리기")}},
        dismissButton={TextButton(onClick={leaveConfirm=false}){Text("계속 작성")}})
    if(regenerateConfirm) AlertDialog(onDismissRequest={regenerateConfirm=false},title={Text("초안을 다시 만들까요?")},
        text={Text("현재 편집 중인 내용은 새 초안으로 바뀝니다. 저장된 일기는 유지됩니다.")},
        confirmButton={TextButton(onClick={regenerateConfirm=false;model.generate()}){Text("다시 생성")}},
        dismissButton={TextButton(onClick={regenerateConfirm=false}){Text("취소")}})
    if(deleteConfirm) AlertDialog(onDismissRequest={deleteConfirm=false},title={Text("이 일기를 삭제할까요?")},
        confirmButton={TextButton(onClick={deleteConfirm=false;model.deleteDiary()},modifier=Modifier.testTag("confirmDiaryDelete")){Text("삭제")}},
        dismissButton={TextButton(onClick={deleteConfirm=false}){Text("취소")}})
    confirmProposal?.let {p->AlertDialog(onDismissRequest={confirmProposal=null},title={Text(if(p.action=="DELETE") "이 일정을 삭제할까요?" else "이 변경을 적용할까요?")},
        text={Text(proposalSummary(p),modifier=Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()))},
        confirmButton={TextButton(onClick={confirmProposal=null;model.confirm(p,true,changed)},modifier=Modifier.testTag("confirmProposal")){Text("확인 후 적용")}},
        dismissButton={TextButton(onClick={confirmProposal=null}){Text("취소")}})}
}
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun MoodChoices(selected: String, enabled: Boolean, choose: (String)->Unit) {
    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Mood.entries.forEach{m->FilterChip(selected=selected==m.name,onClick={choose(m.name)},enabled=enabled,label={Text(m.label)},modifier=Modifier.testTag("mood-${m.name}"))}
    }
}
private fun proposalSummary(proposal: Proposal): String = runCatching {
    val input=Gson().fromJson(proposal.inputJson,ScheduleInput::class.java)
    val event=Schedule(0,input.title,input.startAt,input.endAt,input.date,input.location,input.memo,input.category,input.status,input.notificationEnabled)
    "${input.title}\n${input.date} · ${event.timeLabel()}\n${input.location}\n${input.category.label} · ${input.status.label}\n${input.memo}\n알림: ${if(input.notificationEnabled) "켜짐" else "꺼짐"}"
}.getOrDefault("일정 #${proposal.eventId} · 내용을 확인하지 못했습니다.")
