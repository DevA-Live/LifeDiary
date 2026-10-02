package com.lifediary.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.*
import kotlin.math.*

private val weekNames=listOf("월","화","수","목","금","토","일")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimetableScreen(back: ()->Unit,changed: ()->Unit,model: TimetableViewModel=viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val morningOffset=with(LocalDensity.current){(8*64).dp.roundToPx()}
    var draft by remember {mutableStateOf<RoutineInput?>(null)}
    var editId by remember {mutableStateOf<Long?>(null)}
    var deleteItem by remember {mutableStateOf<WeeklyRoutine?>(null)}
    var showExpired by remember {mutableStateOf(false)}
    fun edit(item: WeeklyRoutine?,input: RoutineInput) {editId=item?.id;draft=input}
    BackHandler {if(!state.busy) {if(draft!=null) draft=null else back()}}
    if(draft!=null) {
        RoutineEditor(draft!!,editId!=null,state.busy,state.error,{draft=null}) {input->
            model.save(editId,input){draft=null;changed()}
        }
        return
    }
    Scaffold(topBar={TopAppBar(title={Text("주간 시간표")},navigationIcon={TextButton(onClick=back){Text("뒤로")}},actions={
        TextButton(onClick={edit(null,RoutineInput())},enabled=!state.busy,modifier=Modifier.testTag("addRoutine")){Text("+ 추가")}
    })}) {padding->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Text("빈칸 터치: 추가 · 길게 드래그: 시간 선택\n일정 터치: 편집 · 일정 길게 드래그: 시간 이동",Modifier.padding(horizontal=12.dp),fontSize=12.sp)
            if(state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let {Text(it,Modifier.padding(8.dp),color=MaterialTheme.colorScheme.error)}
            Row(verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick=model::refresh,enabled=!state.busy){Text("새로고침")}
                Checkbox(checked=showExpired,onCheckedChange={showExpired=it});Text("종료된 시간표 포함",fontSize=12.sp)
            }
            val items=state.items.filter{showExpired||!LocalDate.parse(it.endsOn).isBefore(LocalDate.now())}
            Column(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                Row(Modifier.background(MaterialTheme.colorScheme.primary)) {
                    Text("시간",Modifier.width(48.dp).padding(8.dp),color=Color.White,fontSize=12.sp)
                    weekNames.forEach {Text(it,Modifier.width(96.dp).padding(8.dp),color=Color.White)}
                }
                val vertical=rememberScrollState()
                LaunchedEffect(Unit){vertical.scrollTo(morningOffset)}
                Row(Modifier.verticalScroll(vertical)) {
                    Column(Modifier.width(48.dp)) {repeat(24){hour->Text("%02d:00".format(hour),Modifier.height(64.dp),fontSize=10.sp)}}
                    repeat(7){day->
                        val entries=items.filter{it.daysMask and (1 shl day)!=0}.map{it.copy(endMinute=min(it.endMinute,1440))} +
                            items.filter{it.endMinute>1440&&it.daysMask and (1 shl ((day+6)%7))!=0}.map{it.copy(startMinute=0,endMinute=it.endMinute-1440)}
                        var selection by remember {mutableStateOf<Pair<Int,Int>?>(null)}
                        Box(Modifier.width(96.dp).height(1536.dp).testTag("timetable-day-$day")
                            .pointerInput(state.busy) {
                                detectTapGestures {p->if(!state.busy){val start=snapMinute(p.y,size.height.toFloat());edit(null,RoutineInput(daysMask=1 shl day,startMinute=start,endMinute=min(start+60,1440)))}}
                            }.pointerInput(state.busy) {
                                var anchor=0
                                detectDragGesturesAfterLongPress(onDragStart={p->if(!state.busy){anchor=snapMinute(p.y,size.height.toFloat());selection=anchor to anchor+15}},
                                    onDragCancel={selection=null},onDragEnd={selection?.let{edit(null,RoutineInput(daysMask=1 shl day,startMinute=it.first,endMinute=it.second))};selection=null}) {change,_->
                                    if(!state.busy){change.consume();val end=snapMinute(change.position.y,size.height.toFloat());selection=min(anchor,end) to min(max(anchor,end)+15,1440)}
                                }
                            }) {
                            Column {repeat(48){slot->Box(Modifier.fillMaxWidth().height(32.dp).background(if(slot%2==0) Color(0xFFF1F3F2) else Color(0xFFFAFAF7)).border(0.5.dp,Color(0xFFD5DDD8)))}}
                            // Overlapping blocks get separate lanes so every entry stays selectable.
                            val lanes=mutableListOf<Int>()
                            val placements=entries.sortedBy{it.startMinute}.map {item->val free=lanes.indexOfFirst{it<=item.startMinute};val lane=if(free<0){lanes.add(item.endMinute);lanes.lastIndex}else{lanes[free]=item.endMinute;free};item to lane}
                            val width=96f/max(1,lanes.size)
                            placements.forEach{(item,lane)->
                                var delta by remember(item){mutableStateOf(0f)}
                                Box(Modifier.offset(x=(lane*width).dp,y=(item.startMinute/60f*64).dp).width(width.dp).height(max(24f,(item.endMinute-item.startMinute)/60f*64).dp)
                                    .padding(1.dp).background(categoryColor(item.category),RoundedCornerShape(4.dp)).testTag("routine-${item.id}-$day")
                                    .clickable(enabled=!state.busy){val original=items.first{it.id==item.id};edit(original,original.input())}
                                    .pointerInput(item,state.busy){
                                        detectDragGesturesAfterLongPress(onDragStart={delta=0f},onDragCancel={delta=0f},onDragEnd={
                                            if(!state.busy){val original=items.first{it.id==item.id};val duration=original.endMinute-original.startMinute;val shifted=(original.startMinute+((delta/64.dp.toPx()*60/15).roundToInt()*15)).coerceIn(0,1439)
                                                edit(original,original.input().copy(startMinute=shifted,endMinute=shifted+duration))};delta=0f
                                        }){change,drag->if(!state.busy){change.consume();delta+=drag.y}}
                                    }.padding(4.dp)) {
                                    Column {Text(item.title,color=Color.White,fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                                        Text("${minuteLabel(item.startMinute)}–${minuteLabel(item.endMinute)}",color=Color.White,fontSize=9.sp,maxLines=1,overflow=TextOverflow.Ellipsis)}
                                }
                            }
                            selection?.let{(start,end)->Box(Modifier.offset(y=(start/60f*64).dp).fillMaxWidth().height(((end-start)/60f*64).dp).background(Color(0x6635836D)))}
                        }
                    }
                }
            }
            // A compact list also makes dense/overlapping entries accessible on small screens.
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                items.forEach {item->OutlinedButton(onClick={deleteItem=item},enabled=!state.busy){Text("${item.title} · 관리")}}
            }
        }
    }
    deleteItem?.let{item->AlertDialog(onDismissRequest={deleteItem=null},title={Text(item.title)},text={Text("${item.startsOn} ~ ${item.endsOn}\n${item.zoneId}\n수정·삭제는 이 시간표의 앞으로 남은 미완료 일정을 함께 변경합니다. 과거 일정과 완료·취소·후기가 있는 일정은 보존합니다.")},
        confirmButton={TextButton(onClick={deleteItem=null;edit(item,item.input())}){Text("수정")}},dismissButton={Row {
            TextButton(onClick={model.delete(item.id){changed();deleteItem=null}},enabled=!state.busy,modifier=Modifier.testTag("deleteRoutine")){Text("반복 삭제")}
            TextButton(onClick={deleteItem=null}){Text("닫기")}
        }})}
}

@OptIn(ExperimentalMaterial3Api::class,ExperimentalLayoutApi::class)
@Composable
private fun RoutineEditor(initial: RoutineInput,editing: Boolean,busy: Boolean,error: String?,back: ()->Unit,save: (RoutineInput)->Unit) {
    var value by remember(initial){mutableStateOf(initial)}
    var validation by remember {mutableStateOf<String?>(null)}
    var confirm by remember {mutableStateOf(false)}
    val context=LocalContext.current
    fun date(text: String,set: (String)->Unit){val d=LocalDate.parse(text);DatePickerDialog(context,{_,y,m,day->set(LocalDate.of(y,m+1,day).toString())},d.year,d.monthValue-1,d.dayOfMonth).show()}
    fun time(minute: Int,isEnd: Boolean){TimePickerDialog(context,{_,h,m->val picked=h*60+m;value=if(isEnd)value.copy(endMinute=if(picked<=value.startMinute)picked+1440 else picked)else value.copy(startMinute=picked)},minute%1440/60,minute%60,true).show()}
    Scaffold(topBar={TopAppBar(title={Text(if(editing)"반복 일정 수정" else "반복 일정 추가")},navigationIcon={TextButton(onClick=back,enabled=!busy){Text("취소")}},actions={
        TextButton(enabled=!busy,onClick={
            validation=when {value.title.isBlank()||value.title.length>200->"이름을 1~200자로 입력하세요."
                value.daysMask==0->"요일을 하나 이상 선택하세요."
                value.endMinute<=value.startMinute||value.endMinute-value.startMinute>1440->"종료는 시작 이후 24시간 이내로 지정하세요."
                LocalDate.parse(value.endsOn).isBefore(LocalDate.parse(value.startsOn))->"종료일은 시작일 이후로 지정하세요."
                java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(value.startsOn),LocalDate.parse(value.endsOn))>730->"반복 기간은 최대 2년입니다."
                else->null}
            if(validation==null){if(editing)confirm=true else save(value.copy(title=value.title.trim()))}
        },modifier=Modifier.testTag("saveRoutine")){Text("저장")}
    })}) {padding->Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        (validation?:error)?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        OutlinedTextField(value.title,{value=value.copy(title=it)},label={Text("일정 이름")},enabled=!busy,modifier=Modifier.fillMaxWidth().testTag("routineTitle"))
        Text("매주 반복할 요일")
        FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)){weekNames.forEachIndexed {index,name->FilterChip(selected=value.daysMask and (1 shl index)!=0,onClick={value=value.copy(daysMask=value.daysMask xor (1 shl index))},enabled=!busy,label={Text(name)},modifier=Modifier.testTag("routineWeekday-$index"))}}
        Row {TextButton(onClick={time(value.startMinute,false)},enabled=!busy,modifier=Modifier.testTag("routineStart")){Text("시작 ${minuteLabel(value.startMinute)}")};TextButton(onClick={time(value.endMinute,true)},enabled=!busy){Text("종료 ${minuteLabel(value.endMinute)}")}}
        Text("양쪽 손잡이를 드래그해 시간을 조정할 수 있어요.",fontSize=12.sp)
        Text("종료 시각이 시작보다 이르면 다음날 종료로 입력됩니다. 예: 22:00 → 다음날 02:00",fontSize=12.sp)
        RangeSlider(value=value.startMinute.toFloat()..value.endMinute.toFloat(),onValueChange={range->value=value.copy(startMinute=((range.start/15).roundToInt()*15).coerceAtMost(1439),endMinute=(range.endInclusive/15).roundToInt()*15)},valueRange=0f..2880f,steps=191,enabled=!busy)
        Text("반복 기간 · 이 기간의 앞으로 남은 일정을 생성합니다.")
        TextButton(onClick={date(value.startsOn){value=value.copy(startsOn=it)}},enabled=!busy){Text("시작일 ${value.startsOn}")}
        TextButton(onClick={date(value.endsOn){value=value.copy(endsOn=it)}},enabled=!busy){Text("종료일 ${value.endsOn}")}
        Text("시간대 ${value.zoneId}",fontSize=12.sp)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){Category.entries.forEach{category->FilterChip(selected=value.category==category,onClick={value=value.copy(category=category)},enabled=!busy,label={Text(category.label)})}}
        OutlinedTextField(value.location,{value=value.copy(location=it.take(300))},label={Text("장소")},enabled=!busy,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(value.memo,{value=value.copy(memo=it.take(4000))},label={Text("일정 메모")},enabled=!busy,modifier=Modifier.fillMaxWidth())
        Row(verticalAlignment=Alignment.CenterVertically){Text("종료 알림",Modifier.weight(1f));Switch(checked=value.notificationEnabled,onCheckedChange={value=value.copy(notificationEnabled=it)},enabled=!busy)}
        Text("저장하면 캘린더에도 매주 일정이 표시됩니다. 날짜별 후기는 캘린더의 해당 일정에서 기록하세요.",fontSize=12.sp)
    }}
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("앞으로의 반복 일정을 변경할까요?")},text={Text("이 시간표에서 생성한 미래의 미완료 일정을 새 설정으로 다시 만듭니다. 개별 수정한 미래 일정도 포함되며, 과거·완료·취소·후기 작성 일정은 보존합니다.")},
        confirmButton={TextButton(onClick={confirm=false;save(value.copy(title=value.title.trim()))},modifier=Modifier.testTag("confirmRoutineSave")){Text("변경")}},dismissButton={TextButton(onClick={confirm=false}){Text("취소")}})
}
