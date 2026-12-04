package com.lifediary.app

import android.content.Context
import android.util.AtomicFile
import com.google.gson.*
import java.io.File
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.security.KeyStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.util.Base64
import java.util.UUID

internal class SyncHttpError(val status:Int):Exception("서버 응답 $status")
internal class AccountScheduleClient(private val context:Context,origin:String) {
 val origin:String
 private val gson=GsonBuilder().serializeNulls().create()
 private var access:String?=null
 private var refresh:String?=null
 var account:String?=null;private set
 private var storage:AtomicFile?=null
 var state:JsonObject=empty();private set
 init {val uri=URI(origin.trim());require(uri.scheme=="https" && !uri.host.isNullOrBlank() && uri.rawUserInfo==null && uri.rawQuery==null && uri.rawFragment==null && (uri.path.isNullOrEmpty()||uri.path=="/")){"HTTPS 서버 주소를 확인하세요."};this.origin=uri.toString().trimEnd('/')}
 private fun hash(s:String)=java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(""){"%02x".format(it)}
 private val credentials get()=context.getSharedPreferences("schedule_sync_auth",Context.MODE_PRIVATE)
 private fun key():SecretKey {val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)};return (ks.getKey("lifediary-sync-refresh",null) as? SecretKey)?:KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{init(KeyGenParameterSpec.Builder("lifediary-sync-refresh",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())}.generateKey()}
 private fun saveTokens(tokens:JsonObject){
  val token=tokens.get("refreshToken").asString;val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());val encoded=Base64.encodeToString(cipher.iv+cipher.doFinal(token.toByteArray()),Base64.NO_WRAP)
  check(credentials.edit().putString(hash(origin),encoded).commit()){ "인증 정보를 안전하게 저장하지 못했습니다." };access=tokens.get("accessToken").asString;refresh=token
 }
 private fun raw(path:String,body:JsonObject?=null,signed:Boolean=true):JsonObject {
  val connection=URL(origin+"/api/v2"+path).openConnection() as HttpsURLConnection
  try {connection.instanceFollowRedirects=false;connection.connectTimeout=15000;connection.readTimeout=30000;connection.setRequestProperty("Accept","application/json");if(signed){require(access!=null){"로그인이 필요합니다."};connection.setRequestProperty("Authorization","Bearer $access")}
   if(body!=null){connection.requestMethod="POST";connection.doOutput=true;connection.setRequestProperty("Content-Type","application/json");connection.outputStream.use{it.write(gson.toJson(body).toByteArray())}}
   if(connection.responseCode !in 200..299)throw SyncHttpError(connection.responseCode)
   if(connection.responseCode==204)return JsonObject()
   return connection.inputStream.bufferedReader().use{JsonParser.parseReader(it).asJsonObject}
  }finally{connection.disconnect()}
 }
 private fun authenticated(path:String,body:JsonObject?=null):JsonObject {try{return raw(path,body)}catch(e:SyncHttpError){if(e.status!=401)throw e;val token=refresh?:throw e;saveTokens(raw("/auth/mobile/refresh",JsonObject().apply{addProperty("token",token)},false));return raw(path,body)}}
 @Synchronized fun login(email:String,password:String){saveTokens(raw("/auth/mobile/login",JsonObject().apply{addProperty("email",email);addProperty("password",password)},false));attach()}
 @Synchronized fun restore():Boolean {val value=credentials.getString(hash(origin),null)?:return false;val bytes=Base64.decode(value,Base64.NO_WRAP);require(bytes.size>12);val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)));refresh=String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)));saveTokens(raw("/auth/mobile/refresh",JsonObject().apply{addProperty("token",refresh)},false));attach();return true}
 private fun attach(){val who=authenticated("/auth/me").get("id").asString;val file=AtomicFile(File(context.filesDir,"account-schedules-${hash(origin+"|"+who)}.json"));val loaded=if(file.baseFile.exists())file.openRead().bufferedReader().use{JsonParser.parseReader(it).asJsonObject}else empty();storage=file;state=loaded;account=who}
 @Synchronized fun logout(){authenticated("/auth/logout",JsonObject());check(credentials.edit().remove(hash(origin)).commit());access=null;refresh=null;account=null;storage=null;state=empty()}
 private fun commit(next:JsonObject){val file=checkNotNull(storage);val output=file.startWrite();try{output.write(gson.toJson(next).toByteArray());file.finishWrite(output)}catch(e:Exception){file.failWrite(output);throw e};state=next}
 @Synchronized fun enqueue(id:String,action:String,base:String?,payload:JsonObject?){require(account!=null);require(state.getAsJsonArray("outbox").none{it.asJsonObject.get("entityId").asString==id}){"먼저 이 일정의 미전송 변경/충돌을 해결하세요."};val next=state.deepCopy();next.getAsJsonArray("outbox").add(JsonObject().apply{addProperty("operationId",UUID.randomUUID().toString());addProperty("entityType","SCHEDULE");addProperty("entityId",id);addProperty("action",action);add("baseRevision",base?.let{JsonPrimitive(it)}?:JsonNull.INSTANCE);add("payload",payload?:JsonNull.INSTANCE)});commit(next)}
 @Synchronized fun resolve(operation:String,local:Boolean){val next=state.deepCopy();val out=next.getAsJsonArray("outbox");val index=out.indexOfFirst{it.asJsonObject.get("operationId").asString==operation};require(index>=0);val op=out[index].asJsonObject;out.remove(index);if(local){val current=next.getAsJsonObject("records").get(op.get("entityId").asString)?.asJsonObject;require(current!=null && !current.get("deleted").asBoolean && op.get("action").asString!="CREATE"){"삭제된 일정은 자동 복원하지 않습니다."};op.remove("conflict");op.addProperty("operationId",UUID.randomUUID().toString());op.addProperty("baseRevision",current.get("revision").asString);out.add(op)};commit(next)}
 @Synchronized fun sync(){
  check(authenticated("/auth/me").get("id").asString==account){"계정이 변경됐습니다."}
  for(item in state.getAsJsonArray("outbox").deepCopy()) {val op=item.asJsonObject;if(op.get("conflict")?.asBoolean==true)continue
   try{val wire=op.deepCopy().apply{remove("conflict")};val ack=authenticated("/sync/push",wire);val next=state.deepCopy();val row=ack.getAsJsonObject("record");val existing=next.getAsJsonObject("records").get(row.get("id").asString)?.asJsonObject;if((existing?.get("revision")?.asLong?:0)<=row.get("revision").asLong)next.getAsJsonObject("records").add(row.get("id").asString,row);removeOperation(next,op.get("operationId").asString);commit(next)}
   catch(e:SyncHttpError){if(e.status !in listOf(400,404,409,410))throw e;val next=state.deepCopy();next.addProperty("cursor","0");next.getAsJsonArray("outbox").first{it.asJsonObject.get("operationId")==op.get("operationId")}.asJsonObject.addProperty("conflict",true);commit(next)}
  }
  val pull=try{authenticated("/sync/pull?cursor="+state.get("cursor").asString)}catch(e:SyncHttpError){if(e.status!=409)throw e;commit(state.deepCopy().apply{addProperty("cursor","0")});authenticated("/sync/pull?cursor=0")}
  val next=state.deepCopy();if(next.get("cursor").asString=="0")next.add("records",JsonObject());for(row in pull.getAsJsonArray("records"))next.getAsJsonObject("records").add(row.asJsonObject.get("id").asString,row);next.add("cursor",pull.get("cursor"));commit(next)
 }
 private fun removeOperation(next:JsonObject,id:String){val list=next.getAsJsonArray("outbox");val index=list.indexOfFirst{it.asJsonObject.get("operationId").asString==id};if(index>=0)list.remove(index)}
 companion object {fun empty()=JsonObject().apply{addProperty("cursor","0");add("records",JsonObject());add("outbox",JsonArray())}}
}


