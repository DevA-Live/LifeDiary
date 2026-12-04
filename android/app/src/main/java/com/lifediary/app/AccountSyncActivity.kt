package com.lifediary.app
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.gson.*
import java.util.UUID

class AccountSyncActivity:ComponentActivity(){override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{MaterialTheme{AccountScheduleScreen(this)}}}}
@Composable private fun AccountScheduleScreen(context:ComponentActivity){
 val prefs=remember{context.getSharedPreferences("sync_ui",0)}
 var origin by remember{mutableStateOf(prefs.getString("origin","")?:"")};var email by remember{mutableStateOf("")};var password by remember{mutableStateOf("")}
 var client by remember{mutableStateOf<AccountScheduleClient?>(null)};var state by remember{mutableStateOf(AccountScheduleClient.empty())};var busy by remember{mutableStateOf(false)};var message by remember{mutableStateOf("")}
 var title by remember{mutableStateOf("")};var date by remember{mutableStateOf("")};var memo by remember{mutableStateOf("")};var editing by remember{mutableStateOf<JsonObject?>(null)};var conflict by remember{mutableStateOf<String?>(null)}
 val scope=rememberCoroutineScope()
 fun work(action:()->Unit){if(busy)return;busy=true;scope.launch{try{withContext(Dispatchers.IO){action()};state=client?.state?.deepCopy()?:AccountScheduleClient.empty();message=""}catch(e:Exception){state=client?.state?.deepCopy()?:state;message="완료되지 않았습니다. 미전송 내용은 보존됩니다. ${e.message}"}finally{busy=false}}}
 fun sync(){val current=client?:return;work{current.sync()}}
 val lifecycle=LocalLifecycleOwner.current.lifecycle
 val resumeSync by rememberUpdatedState(newValue={sync()})
 DisposableEffect(lifecycle){
  val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_RESUME)resumeSync()};lifecycle.addObserver(observer)
  val connectivity=context.getSystemService(android.net.ConnectivityManager::class.java)
  val network=object:android.net.ConnectivityManager.NetworkCallback(){override fun onAvailable(network:android.net.Network){scope.launch{resumeSync()}}}
  connectivity.registerDefaultNetworkCallback(network)
  onDispose{lifecycle.removeObserver(observer);connectivity.unregisterNetworkCallback(network)}
 }
 Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
  Text("계정 일정 동기화",style=MaterialTheme.typography.headlineSmall);Text("기존 기기/레거시 일정은 자동 이전하지 않습니다.")
  if(client==null){
   OutlinedTextField(origin,{origin=it},label={Text("HTTPS 서버 주소")},enabled=!busy);OutlinedTextField(email,{email=it},label={Text("이메일")},enabled=!busy);OutlinedTextField(password,{password=it},label={Text("비밀번호")},visualTransformation=PasswordVisualTransformation(),enabled=!busy)
   Button(enabled=!busy,onClick={val address=origin;val inputEmail=email;val inputPassword=password;password="";work{val c=AccountScheduleClient(context,address);c.login(inputEmail,inputPassword);client=c;prefs.edit().putString("origin",c.origin).apply();c.sync()}}){Text("로그인")}
   Button(enabled=!busy,onClick={val address=origin;work{val c=AccountScheduleClient(context,address);check(c.restore()){"저장된 로그인 없음"};client=c;c.sync()}}){Text("로그인 복원")}
  }else{
   Text("계정 ${client!!.account}");Text("미전송 ${state.getAsJsonArray("outbox").size()}개")
   Button(enabled=!busy,onClick={sync()}){Text("동기화 / 새로고침")}
   Button(enabled=!busy,onClick={val current=client!!;work{current.logout();client=null;editing=null;title="";date="";memo=""}}){Text("로그아웃 (미전송 기록 보존)")}
   OutlinedTextField(title,{title=it},label={Text("일정 이름")},enabled=!busy);OutlinedTextField(date,{date=it},label={Text("날짜 YYYY-MM-DD")},enabled=!busy&&(editing==null||editing!!.getAsJsonObject("payload").get("timeType").asString=="DATE_ONLY"));OutlinedTextField(memo,{memo=it},label={Text("메모")},enabled=!busy)
   Button(enabled=!busy,onClick={try{require(title.isNotBlank());val old=editing;val payload=old?.getAsJsonObject("payload")?.deepCopy()?:JsonObject().apply{addProperty("timeType","DATE_ONLY");for(k in listOf("endDateExclusive","startAt","endAt","zoneId"))add(k,JsonNull.INSTANCE);addProperty("category","OTHER");addProperty("status","UPCOMING");addProperty("location","");addProperty("notificationEnabled",false)};payload.addProperty("title",title);payload.addProperty("memo",memo);if(payload.get("timeType").asString=="DATE_ONLY"){java.time.LocalDate.parse(date);payload.addProperty("date",date)};val current=client!!;work{current.enqueue(old?.get("id")?.asString?:UUID.randomUUID().toString(),if(old==null)"CREATE" else "UPDATE",old?.get("revision")?.asString,payload);editing=null;title="";date="";memo="";current.sync()}}catch(e:Exception){message="이름과 날짜를 확인하세요."}}){Text(if(editing==null)"새 일정 저장" else "수정 저장")}
   if(editing!=null)TextButton(onClick={editing=null;title="";date="";memo=""}){Text("편집 취소")}
   for((_,value)in state.getAsJsonObject("records").entrySet()){val row=value.asJsonObject;if(!row.get("deleted").asBoolean){val payload=row.getAsJsonObject("payload");HorizontalDivider();Text(payload.get("title").asString);Text(payload.get("date").takeUnless{it.isJsonNull}?.asString?:payload.get("startAt").takeUnless{it.isJsonNull}?.asString?:"");Text(payload.get("memo").asString);Row{TextButton(enabled=!busy,onClick={editing=row.deepCopy();title=payload.get("title").asString;memo=payload.get("memo").asString;date=payload.get("date").takeUnless{it.isJsonNull}?.asString?:""}){Text("수정")};TextButton(enabled=!busy,onClick={val current=client!!;work{current.enqueue(row.get("id").asString,"DELETE",row.get("revision").asString,null);current.sync()}}){Text("삭제")}}}}
   Text("미전송 / 충돌 보관함")
   for(value in state.getAsJsonArray("outbox")){val op=value.asJsonObject;Text(op.get("action").asString+" "+op.get("payload").toString());if(op.get("conflict")?.asBoolean==true)TextButton(enabled=!busy,onClick={conflict=op.get("operationId").asString}){Text("충돌 해결")}}
  }
  if(busy)CircularProgressIndicator();if(message.isNotEmpty())Text(message)
 }
 if(conflict!=null)AlertDialog(onDismissRequest={conflict=null},title={Text("충돌 해결")},text={Text("서버 버전을 선택하면 보관한 내 변경을 버립니다. 삭제된 일정은 자동 복원하지 않습니다.")},confirmButton={TextButton(onClick={val id=conflict!!;conflict=null;val current=client!!;work{current.resolve(id,true);current.sync()}}){Text("내 변경 다시 적용")}},dismissButton={TextButton(onClick={val id=conflict!!;conflict=null;val current=client!!;work{current.resolve(id,false);current.sync()}}){Text("서버 버전 사용")}})
}

