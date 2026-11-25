package com.lifediary.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.*
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EventEditor(event: Schedule?, selected: LocalDate, busy: Boolean, serverError: String?, events: List<Schedule>, dismiss: () -> Unit, save: (ScheduleInput) -> Unit) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val initialStart = event?.startAt?.let { Instant.parse(it).atZone(zone).toLocalDateTime() } ?: selected.atTime(LocalTime.now().withSecond(0).withNano(0))
    val initialEnd = event?.endAt?.let { Instant.parse(it).atZone(zone).toLocalDateTime() } ?: initialStart.plusHours(1)
    var title by rememberSaveable(event?.id) { mutableStateOf(event?.title.orEmpty()) }
    var date by rememberSaveable(event?.id) { mutableStateOf((event?.startDate() ?: selected).toString()) }
    var start by rememberSaveable(event?.id) { mutableStateOf(initialStart.toString()) }
    var end by rememberSaveable(event?.id) { mutableStateOf(initialEnd.toString()) }
    var timed by rememberSaveable(event?.id) { mutableStateOf(event == null || event.startAt != null) }
    var hasEnd by rememberSaveable(event?.id) { mutableStateOf(event == null || event.endAt != null) }
    var location by rememberSaveable(event?.id) { mutableStateOf(event?.location.orEmpty()) }
    var memo by rememberSaveable(event?.id) { mutableStateOf(event?.memo.orEmpty()) }
    var category by rememberSaveable(event?.id) { mutableStateOf((event?.category ?: Category.OTHER).name) }
    var status by rememberSaveable(event?.id) { mutableStateOf((event?.status ?: EventStatus.UPCOMING).name) }
    var notification by rememberSaveable(event?.id) { mutableStateOf(event?.notificationEnabled ?: false) }
    var validation by remember { mutableStateOf<String?>(null) }
    var dirty by rememberSaveable { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var pendingSave by remember {mutableStateOf<ScheduleInput?>(null)}
    pendingSave?.let {input->
        val conflicts=scheduleConflicts(input,events,event?.id)
        AlertDialog(onDismissRequest={pendingSave=null},title={Text("겹치는 일정이 있어요")},
            text={Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())) {
                Text("숨긴 시간표도 포함해서 확인했어요. 그래도 저장할까요?")
                conflicts.forEach{Text("• ${it.title} · ${it.timeLabel()}")}
            }},confirmButton={TextButton(onClick={pendingSave=null;save(input)},modifier=Modifier.testTag("saveDespiteConflict")){Text("그래도 저장")}},
            dismissButton={TextButton(onClick={pendingSave=null}){Text("돌아가서 수정")}})
    }
    fun leave() { if (dirty) discard = true else dismiss() }
    BackHandler { if (!busy) leave() }
    fun changeStart(value: LocalDateTime) {
        end = endAfterStartChange(LocalDateTime.parse(start), LocalDateTime.parse(end), value).toString()
        dirty = true; start = value.toString(); date = value.toLocalDate().toString()
    }
    fun pickDate(current: LocalDate, picked: (LocalDate) -> Unit) {
        DatePickerDialog(context, { _, year, month, day -> dirty = true; picked(LocalDate.of(year, month + 1, day)) }, current.year, current.monthValue - 1, current.dayOfMonth).show()
    }
    fun pickTime(current: LocalDateTime, picked: (LocalDateTime) -> Unit) {
        TimePickerDialog(context, { _, hour, minute -> dirty = true; picked(current.withHour(hour).withMinute(minute).withSecond(0).withNano(0)) }, current.hour, current.minute, android.text.format.DateFormat.is24HourFormat(context)).show()
    }
    Scaffold(topBar = { TopAppBar(title = { Text(if (event == null) "새 일정" else "일정 수정") }, navigationIcon = { TextButton(enabled = !busy, onClick = ::leave) { Text("취소") } }, actions = {
        TextButton(enabled = !busy, modifier = Modifier.testTag("saveEvent"), onClick = {
            try {
                require(title.isNotBlank() && title.length <= 200) { "제목을 1~200자로 입력하세요." }
                require(location.length <= 300 && memo.length <= 4000) { "장소는 300자, 메모는 4,000자까지 입력할 수 있습니다." }
                val startLocal = LocalDateTime.parse(start)
                val endLocal = LocalDateTime.parse(end)
                // Reject nonexistent local times during daylight-saving transitions.
                if (timed) require(zone.rules.getValidOffsets(startLocal).isNotEmpty()) { "이 시간은 현재 시간대에 존재하지 않습니다." }
                if (timed && hasEnd) require(zone.rules.getValidOffsets(endLocal).isNotEmpty() && endLocal.atZone(zone).toInstant().isAfter(startLocal.atZone(zone).toInstant())) { "종료는 시작 시간 이후여야 합니다." }
                validation = null
                val input=ScheduleInput(title.trim(), if (timed) startLocal.atZone(zone).toInstant().toString() else null,
                    if (timed && hasEnd) endLocal.atZone(zone).toInstant().toString() else null, date, location.trim(), memo.trim(), Category.valueOf(category), EventStatus.valueOf(status), notification)
                if(scheduleConflicts(input,events,event?.id).isEmpty())save(input)else pendingSave=input
            } catch (e: IllegalArgumentException) { validation = e.message }
        }) { Text(if (busy) "저장 중" else "저장") }
    }) }) { padding ->
        Column(Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            (validation ?: serverError)?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("formError")) }
            OutlinedTextField(title, { title = it; dirty = true }, label = { Text("제목 *") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("titleInput"))
            OutlinedButton(enabled = !busy, onClick = { pickDate(LocalDate.parse(date)) { day -> date = day.toString(); changeStart(day.atTime(LocalDateTime.parse(start).toLocalTime())) } }, modifier = Modifier.fillMaxWidth().testTag("datePicker")) { Text("날짜 · $date") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("시간 지정", Modifier.weight(1f))
                Switch(checked = timed, onCheckedChange = { timed = it; dirty = true }, enabled = !busy, modifier = Modifier.testTag("timedSwitch"))
            }
            if (timed) {
                val startValue = LocalDateTime.parse(start)
                val endValue = LocalDateTime.parse(end)
                OutlinedButton(enabled = !busy, onClick = { pickTime(startValue, ::changeStart) }, modifier = Modifier.fillMaxWidth().testTag("startTime")) { Text("시작 · ${startValue.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))}") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("종료 시간 지정", Modifier.weight(1f))
                    Switch(checked = hasEnd, onCheckedChange = { hasEnd = it; dirty = true }, enabled = !busy)
                }
                if (hasEnd) {
                    OutlinedButton(enabled = !busy, onClick = { pickDate(endValue.toLocalDate()) { end = it.atTime(endValue.toLocalTime()).toString() } }, modifier = Modifier.fillMaxWidth()) { Text("종료 날짜 · ${endValue.toLocalDate()}") }
                    OutlinedButton(enabled = !busy, onClick = { pickTime(endValue) { end = it.toString() } }, modifier = Modifier.fillMaxWidth().testTag("endTime")) { Text("종료 · ${endValue.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))}") }
                    Text("${startValue.format(DateTimeFormatter.ofPattern("M월 d일 HH:mm"))} → ${endValue.format(DateTimeFormatter.ofPattern("M월 d일 HH:mm"))}", modifier = Modifier.testTag("timeRangeSummary"))
                    if (endValue.toLocalDate().isAfter(startValue.toLocalDate())) Text("종료 날짜가 다음 날 이후입니다. 자정 이후까지 이어지는 일정인지 확인해 주세요.", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }
                Text("기기 시간대: ${zone.id}", style = MaterialTheme.typography.labelSmall)
            } else Text("날짜만 저장합니다. 시간은 지정하지 않습니다.", style = MaterialTheme.typography.bodySmall)
            Text("카테고리", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Category.entries.forEach { item -> FilterChip(selected = category == item.name, onClick = { category = item.name; dirty = true }, enabled = !busy, label = { Text(item.label) }) }
            }
            OutlinedTextField(location, { location = it; dirty = true }, label = { Text("장소") }, enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("locationInput"))
            OutlinedTextField(memo, { memo = it; dirty = true }, label = { Text("메모") }, enabled = !busy, minLines = 3, modifier = Modifier.fillMaxWidth().testTag("memoInput"))
            if (event != null) {
                Text("상태")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { EventStatus.entries.forEach { item -> FilterChip(selected = status == item.name, onClick = { status = item.name; dirty = true }, enabled = !busy, label = { Text(item.label) }) } }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("종료 알림 요청", Modifier.weight(1f))
                Switch(checked = notification, onCheckedChange = { notification = it; dirty = true }, enabled = !busy)
            }
            Text("종료 시간이 있는 일정은 기기에 종료 알림을 예약합니다. 메뉴의 알림 설정에서 권한을 허용해 주세요.", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("작성 내용을 버릴까요?") }, confirmButton = { TextButton(onClick = dismiss) { Text("버리기") } }, dismissButton = { TextButton(onClick = { discard = false }) { Text("계속 작성") } })
}
