package com.lifediary.app

import android.os.Bundle
import android.content.Intent
import android.Manifest
import android.app.AlarmManager
import android.os.Build
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.*
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var reviewEvent by mutableStateOf<Long?>(null)
    private var detailEvent by mutableStateOf<Long?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        detailEvent = intent.getLongExtra("detailEventId",-1).takeIf{it>0}
        reviewEvent = intent.getLongExtra("reviewEventId",-1).takeIf { it > 0 }
        EndNotifications.channel(this)
        EndNotifications.restore(this)
        enableEdgeToEdge()
        setContent { MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF315B4C), background = Color(0xFFFAFAF7))) { ScheduleScreen(detailEvent=detailEvent, consumeDetail={detailEvent=null;intent.removeExtra("detailEventId")}, reviewEvent = reviewEvent, consumeReview = { reviewEvent = null; intent.removeExtra("reviewEventId") }) } }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        detailEvent = intent.getLongExtra("detailEventId",-1).takeIf{it>0}
        reviewEvent = intent.getLongExtra("reviewEventId",-1).takeIf { it > 0 }
    }
}
fun categoryColor(category: Category): Color = when(category) {
    Category.SCHOOL -> Color(0xFF4266AF); Category.WORK -> Color(0xFF8E5BAC)
    Category.APPOINTMENT -> Color(0xFFBA6172); Category.EXERCISE -> Color(0xFF35836D)
    Category.PERSONAL -> Color(0xFFB07732); Category.OTHER -> Color(0xFF68757E)
}
enum class CalendarMode(val label: String) { MONTH("월"), WEEK("주"), DAY("일") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen(model: ScheduleViewModel = viewModel(), reviewEvent: Long? = null, consumeReview: () -> Unit = {}, detailEvent: Long? = null, consumeDetail: ()->Unit = {}) {
    val state by model.state.collectAsStateWithLifecycle()
    var selectedText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var monthText by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var modeName by rememberSaveable { mutableStateOf(CalendarMode.MONTH.name) }
    var screen by rememberSaveable { mutableStateOf("calendar") }
    var detailId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var importConfirm by remember {mutableStateOf(false)}
    var reminderRevision by remember {mutableStateOf(0)}
    var confirmDelete by remember { mutableStateOf(false) }
    val selected = LocalDate.parse(selectedText)
    val month = YearMonth.parse(monthText)
    val mode = CalendarMode.valueOf(modeName)
    val detail = state.items.find { it.id == detailId }
    val journal: JournalViewModel = viewModel()
    val journalState by journal.state.collectAsStateWithLifecycle()
    val appContext = LocalContext.current
    val calendarPreferences=remember{appContext.getSharedPreferences("calendar_display",0)}
    var showTimetable by rememberSaveable {mutableStateOf(calendarPreferences.getBoolean("show_timetable",false))}
    val calendarEvents=state.items.filter{showTimetable||it.routineId==null}
    var notificationSettings by remember { mutableStateOf(false) }
    var notificationEnabled by remember { mutableStateOf(EndNotifications.enabled(appContext)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { EndNotifications.restore(appContext) }
    fun openJournal(page: String, type: String, event: Schedule? = null) {
        journal.open(page, AiContext(type, (event?.startDate() ?: selected).toString(), event?.id))
        screen = "journal"
    }
    LaunchedEffect(detailEvent,state.initialized){if(detailEvent!=null&&state.initialized){detailId=detailEvent;screen="detail";consumeDetail()}}
    LaunchedEffect(reviewEvent,state.initialized) {
        if(reviewEvent != null && state.initialized) {
            if(state.items.none{it.id==reviewEvent}) {
                android.widget.Toast.makeText(appContext,"삭제되었거나 찾을 수 없는 일정입니다.",android.widget.Toast.LENGTH_SHORT).show()
                consumeReview();return@LaunchedEffect
            }
            journal.open("review", AiContext("EVENT_REVIEW", state.items.find { it.id == reviewEvent }?.startDate()?.toString() ?: selectedText, reviewEvent))
            screen = "journal"
            consumeReview()
        }
    }
    BackHandler(screen != "calendar" && !state.busy) { screen = "calendar"; model.clearError() }
    if (!state.initialized) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text("Life Diary", style = MaterialTheme.typography.headlineLarge)
                Text("당신의 하루를 기억합니다.")
                CircularProgressIndicator()
            }
        }
        return
    }
    if (screen == "editor") {
        val event = state.items.find { it.id == editingId }
        EventEditor(event, selected, state.busy, state.error, state.items, { screen = if (detailId != null) "detail" else "calendar"; model.clearError() }) { input ->
            model.save(editingId, input) { selectedText = input.date; monthText = YearMonth.from(LocalDate.parse(input.date)).toString(); screen = "calendar"; detailId = null }
        }
        return
    }
    if (screen == "journal") {
        JournalScreen(journal, state.items, { screen = "calendar"; model.refresh() }, model::refresh)
        return
    }
    if(screen=="timetable") {
        TimetableScreen({screen="calendar";model.refresh()},model::refresh)
        return
    }
    if (notificationSettings) AlertDialog(onDismissRequest={notificationSettings=false},
        title={Text("종료 알림 설정")}, text={
            Column {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("종료 알림", Modifier.weight(1f))
                    Switch(checked=notificationEnabled,onCheckedChange={notificationEnabled=it;EndNotifications.setEnabled(appContext,it)})
                }
                Text("일정별 알림을 켜면 종료 후 감정과 메모를 기록할 수 있어요.")
                TextButton(onClick={
                    if(Build.VERSION.SDK_INT>=33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else appContext.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,appContext.packageName))
                }){Text("알림 표시 허용")}
                TextButton(onClick={
                    if(Build.VERSION.SDK_INT>=31 && !appContext.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
                        appContext.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:${appContext.packageName}")))
                }){Text("정확한 시간 알림 허용")}
                Text("정확한 알림 권한이 없으면 기기 절전 상태에 따라 늦게 도착할 수 있어요.",style=MaterialTheme.typography.bodySmall)
            }
        },confirmButton={TextButton(onClick={notificationSettings=false}){Text("닫기")}})
    if(importConfirm) AlertDialog(onDismissRequest={importConfirm=false},title={Text("기존 서버 기록 가져오기")},text={Text("처음 한 번 PC 서버를 켜고 가져오세요. 일정·시간표·후기·일기·대화를 기기에 복사합니다. 서버 원본과 기존 기기 기록은 유지합니다. 이후 일반 기록은 오프라인으로 저장됩니다.")},confirmButton={TextButton(onClick={importConfirm=false;model.importServer();scope.launch{drawerState.close()}}){Text("가져오기")}},dismissButton={TextButton(onClick={importConfirm=false}){Text("취소")}})
    ModalNavigationDrawer(drawerState = drawerState, gesturesEnabled = screen == "calendar", drawerContent = {
        ModalDrawerSheet {
            Text("Life Diary", Modifier.padding(24.dp), style = MaterialTheme.typography.headlineSmall)
            Text("기기에 저장 · AI만 서버 연결", Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            NavigationDrawerItem(label={Text("Diary")},selected=false,onClick={openJournal("list","DIARY");scope.launch{drawerState.close()}})
            NavigationDrawerItem(label={Text("지난 AI 대화")},selected=false,onClick={openJournal("history","GENERAL");scope.launch{drawerState.close()}})
            NavigationDrawerItem(label={Text("기존 서버 기록 가져오기")},selected=false,onClick={importConfirm=true})
            NavigationDrawerItem(label={Text("계정 일정 동기화")},selected=false,onClick={appContext.startActivity(android.content.Intent(appContext,AccountSyncActivity::class.java))})
            NavigationDrawerItem(label={Text("알림 설정")},selected=false,onClick={notificationSettings=true;scope.launch{drawerState.close()}})
            HorizontalDivider(Modifier.padding(vertical = 16.dp))
            CalendarMode.entries.forEach { item ->
                NavigationDrawerItem(label = { Text("Calendar · ${item.label} 보기") }, selected = item == mode,
                    onClick = { modeName = item.name; scope.launch { drawerState.close() } }, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
    }) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(if (screen == "detail") "일정 상세" else "${month.year}년 ${month.monthValue}월", fontWeight = FontWeight.SemiBold) },
            navigationIcon = {
                if (screen == "detail") TextButton(onClick = { screen = "calendar"; model.clearError() }, enabled = !state.busy) { Text("뒤로") }
                else TextButton(onClick = { scope.launch { drawerState.open() } }) { Text("☰", fontSize = 24.sp) }
            }, actions = {
                if(screen=="calendar") {
                    TextButton(onClick={screen="timetable"},contentPadding=PaddingValues(4.dp),modifier=Modifier.testTag("openTimetable")){Text("시간표",fontSize=12.sp)}
                    TextButton(onClick={openJournal("chat","CALENDAR")},contentPadding=PaddingValues(4.dp),modifier=Modifier.testTag("calendarAi")){Text("AI 대화",fontSize=12.sp)}
                }
                if (screen == "calendar") TextButton(onClick = { editingId = null; detailId = null; model.clearError(); screen = "editor" }, enabled = !state.busy, modifier = Modifier.testTag("addEvent")) { Text("+", fontSize = 30.sp) }
            })
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if(state.items.isEmpty()&&screen=="calendar") TextButton(onClick={importConfirm=true},enabled=!state.busy){Text("이전 기록이 있다면: 서버에서 기기로 가져오기")}
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.notice?.let {Text(it,Modifier.padding(12.dp),color=MaterialTheme.colorScheme.primary)}
            state.error?.let { message ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = model::refresh, enabled = !state.busy) { Text("재시도") }
                }
            }
            if (screen == "detail") {
                if (detail == null) Text("일정을 찾을 수 없습니다.", Modifier.padding(24.dp))
                else Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(detail.title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.testTag("detailTitle"))
                    Text("${detail.startDate()} · ${detail.category.label}", color = categoryColor(detail.category))
                    Text(detail.timeLabel())
                    if(detail.routineId!=null) Text("주간 시간표에서 생성한 일정 · 전체 반복 변경은 시간표에서 할 수 있어요.",style=MaterialTheme.typography.bodySmall)
                    Text("상태 · ${detail.statusLabel()}")
                    Text("장소 · ${detail.location?.takeIf { it.isNotBlank() } ?: "미지정"}")
                    Text("일정 메모",style=MaterialTheme.typography.titleSmall)
                    Text(detail.memo?.takeIf { it.isNotBlank() } ?: "메모가 없습니다.")
                    Text(if (detail.notificationEnabled) "종료 알림 켜짐 · 기기 알림 권한이 필요합니다." else "종료 알림 꺼짐", style = MaterialTheme.typography.bodySmall)
                    Button(onClick={openJournal("review","EVENT_REVIEW",detail)},enabled=!state.busy,modifier=Modifier.testTag("openReview")){Text("일정 후기 추가 / 수정")}
                    val reminder=remember(detail,reminderRevision){LocalStore.get(appContext).get("reminder",detail.id,MemoReminder::class.java)}
                    reminder?.let{Text("메모 리마인드: ${Instant.parse(it.at).atZone(ZoneId.systemDefault()).toLocalDateTime()}")}
                    Row {
                        TextButton(onClick={val now=LocalDateTime.now().plusHours(1)
                            android.app.DatePickerDialog(appContext,{_,y,m,d->android.app.TimePickerDialog(appContext,{_,h,min->
                                val at=LocalDateTime.of(y,m+1,d,h,min).atZone(ZoneId.systemDefault()).toInstant()
                                runCatching{MemoReminders.save(appContext,detail.id,at);reminderRevision++}.onFailure{
                                    android.widget.Toast.makeText(appContext,it.message ?: "리마인드를 저장하지 못했어요.",android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },now.hour,now.minute,true).show()},now.year,now.monthValue-1,now.dayOfMonth).show()
                        },enabled=!state.busy&&detail.status!=EventStatus.COMPLETED&&detail.status!=EventStatus.CANCELED){Text("메모 리마인드 설정")}
                        if(reminder!=null) TextButton(onClick={MemoReminders.cancel(appContext,detail.id);reminderRevision++}){Text("해제")}
                    }
                    TextButton(onClick={openJournal("chat","EVENT_REVIEW",detail)},enabled=!state.busy){Text("이 일정으로 AI 대화")}
                    Button(onClick = { editingId = detail.id; model.clearError(); screen = "editor" }, enabled = !state.busy, modifier = Modifier.testTag("editEvent")) { Text("수정") }
                    if (detail.status != EventStatus.COMPLETED) OutlinedButton(onClick = { model.save(detail.id, detail.input().copy(status = EventStatus.COMPLETED)) {} }, enabled = !state.busy) { Text("완료로 표시") }
                    if (detail.status != EventStatus.CANCELED) OutlinedButton(onClick = { model.save(detail.id, detail.input().copy(status = EventStatus.CANCELED)) {} }, enabled = !state.busy) { Text("일정 취소") }
                    TextButton(onClick = { confirmDelete = true }, enabled = !state.busy, modifier = Modifier.testTag("deleteEvent")) { Text("삭제", color = MaterialTheme.colorScheme.error) }
                }
            } else {
                fun move(amount: Long) {
                    if (mode == CalendarMode.MONTH) {
                        val target = month.plusMonths(amount); monthText = target.toString()
                        selectedText = target.atDay(minOf(selected.dayOfMonth, target.lengthOfMonth())).toString()
                    } else {
                        val target = selected.plusDays(amount * if (mode == CalendarMode.WEEK) 7 else 1)
                        selectedText = target.toString(); monthText = YearMonth.from(target).toString()
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { move(-1) }, modifier = Modifier.width(48.dp).testTag("previousPeriod"), contentPadding = PaddingValues(0.dp)) { Text("‹", fontSize = 28.sp) }
                    TextButton(onClick = { selectedText = LocalDate.now().toString(); monthText = YearMonth.now().toString() },
                        modifier = Modifier.testTag("todayNavigation").semantics { contentDescription = "오늘로 이동" }) {
                        Text(when (mode) {
                            CalendarMode.DAY -> relativeDayLabel(selected)
                            CalendarMode.WEEK -> relativeWeekLabel(selected)
                            CalendarMode.MONTH -> relativeMonthLabel(month)
                        })
                    }
                    TextButton(onClick = { move(1) }, modifier = Modifier.width(48.dp).testTag("nextPeriod"), contentPadding = PaddingValues(0.dp)) { Text("›", fontSize = 28.sp) }
                    Spacer(Modifier.weight(1f))
                    CalendarMode.entries.forEach { item -> TextButton(onClick = { modeName = item.name }, modifier = Modifier.width(48.dp).testTag("mode-${item.name}"), contentPadding = PaddingValues(0.dp)) { Text(item.label, fontWeight = if (item == mode) FontWeight.Bold else FontWeight.Normal) } }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal=20.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("시간표 일정 표시",Modifier.weight(1f))
                    Switch(checked=showTimetable,onCheckedChange={showTimetable=it;calendarPreferences.edit().putBoolean("show_timetable",it).apply()},modifier=Modifier.testTag("showTimetable"))
                }
                LazyColumn(Modifier.fillMaxSize().testTag("calendarList")) {
                    item {
                        var drag = 0f
                        Column(Modifier.pointerInput(monthText, selectedText, modeName) {
                            detectHorizontalDragGestures(onDragStart = { drag = 0f }, onHorizontalDrag = { change, delta -> change.consume(); drag += delta }, onDragEnd = { if (kotlin.math.abs(drag) > 80) move(if (drag < 0) 1 else -1) })
                        }) {
                            if (mode != CalendarMode.DAY) CalendarGrid(month, selected, mode, calendarEvents) { day -> selectedText = day.toString(); monthText = YearMonth.from(day).toString() }
                        }
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${selected.monthValue}월 ${selected.dayOfMonth}일", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            TextButton(onClick = model::refresh, enabled = !state.busy) { Text("새로고침") }
                        }
                    }
                    val daily = calendarEvents.filter { it.occursOn(selected) }.sortedWith(compareBy<Schedule> { it.startAt ?: "" }.thenBy { it.id })
                    if (daily.isEmpty()) item { Text(if(!showTimetable&&state.items.any{it.routineId!=null&&it.occursOn(selected)}) "시간표 일정은 숨겨져 있습니다. 위 스위치로 표시할 수 있어요." else "이날은 일정이 없습니다.\n+ 버튼으로 하루를 채워보세요.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(daily, key = { it.id }) { event ->
                        Card(onClick = { detailId = event.id; screen = "detail"; model.clearError() }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().testTag("event-${event.id}"), colors = CardDefaults.cardColors(containerColor = categoryColor(event.category).copy(alpha = .08f))) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(3.dp).height(46.dp).background(categoryColor(event.category)))
                                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                    Text((if (event.status == EventStatus.COMPLETED) "✓ " else "") + event.title, fontWeight = FontWeight.SemiBold)
                                    Text(event.timeLabel(), style = MaterialTheme.typography.bodySmall)
                                    Text("${event.category.label} · ${event.statusLabel()}", style = MaterialTheme.typography.labelSmall, color = categoryColor(event.category))
                                }
                                Text("›")
                            }
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
    }
    if (confirmDelete && detail != null) AlertDialog(onDismissRequest = { if (!state.busy) confirmDelete = false }, title = { Text("일정을 삭제할까요?") }, text = { Text("‘${detail.title}’ 일정이 삭제됩니다.") },
        confirmButton = { TextButton(enabled = !state.busy, modifier = Modifier.testTag("confirmDelete"), onClick = { model.delete(detail.id) { confirmDelete = false; screen = "calendar"; detailId = null } }) { Text("삭제") } },
        dismissButton = { TextButton(enabled = !state.busy, onClick = { confirmDelete = false }) { Text("취소") } })
}

@Composable
private fun CalendarGrid(month: YearMonth, selected: LocalDate, mode: CalendarMode, events: List<Schedule>, select: (LocalDate) -> Unit) {
    Row(Modifier.fillMaxWidth()) { listOf("일", "월", "화", "수", "목", "금", "토").forEach { Text(it, Modifier.weight(1f).wrapContentWidth().padding(6.dp), style = MaterialTheme.typography.labelMedium) } }
    val first = if (mode == CalendarMode.WEEK) selected.minusDays((selected.dayOfWeek.value % 7).toLong()) else month.atDay(1).minusDays((month.atDay(1).dayOfWeek.value % 7).toLong())
    val rows = if (mode == CalendarMode.WEEK) 1 else (month.lengthOfMonth() + month.atDay(1).dayOfWeek.value % 7 + 6) / 7
    repeat(rows) { row ->
        Row(Modifier.fillMaxWidth()) {
            repeat(7) { col ->
                val day = first.plusDays((row * 7 + col).toLong())
                val daily = events.filter { it.occursOn(day) }.sortedBy { it.startAt ?: "" }
                Column(Modifier.weight(1f).heightIn(min = 78.dp).clickable { select(day) }.testTag("day-$day").padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val isSelected = day == selected
                    Text(day.dayOfMonth.toString(), modifier = Modifier.size(28.dp).background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape).then(if (day == LocalDate.now()) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier).wrapContentSize(),
                        color = if (isSelected) Color.White else if (YearMonth.from(day) != month) Color.Gray else MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                    daily.take(2).forEach { event -> Text((if (event.status == EventStatus.COMPLETED) "✓" else "•") + event.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 9.sp, color = categoryColor(event.category), modifier = Modifier.fillMaxWidth()) }
                    if (daily.size > 2) Text("+${daily.size - 2}", fontSize = 9.sp)
                }
            }
        }
    }
}
