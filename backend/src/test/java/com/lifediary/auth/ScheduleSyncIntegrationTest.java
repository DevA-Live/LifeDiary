package com.lifediary.auth;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import java.util.UUID;

class ScheduleSyncIntegrationTest extends DomainApiIntegrationTest {
 ObjectNode op(String id,String action,String revision){
  ObjectNode n=json.createObjectNode();n.put("operationId",UUID.randomUUID().toString());n.put("entityType","SCHEDULE");n.put("entityId",id);n.put("action",action);if(revision==null)n.putNull("baseRevision");else n.put("baseRevision",revision);
  if(action.equals("DELETE"))n.putNull("payload");else{var p=n.putObject("payload");p.put("title","Synthetic schedule");p.put("timeType","DATE_ONLY");p.put("date","2099-12-01");for(String k:new String[]{"endDateExclusive","startAt","endAt","zoneId"})p.putNull(k);p.put("category","OTHER");p.put("status","UPCOMING");p.put("memo","");p.put("location","");p.put("notificationEnabled",false);}return n;
 }
 JsonNode push(String token,ObjectNode n,int status)throws Exception{return call(post("/api/v2/sync/push"),token,n,status);}
 @Test void threeClientsCrudReplayConflictAndTombstone()throws Exception{
  String a=account(),id=UUID.randomUUID().toString();var create=op(id,"CREATE",null);
  var first=push(a,create,200);assertThat(push(a,create.deepCopy(),200)).isEqualTo(first);
  assertThat(call(get("/api/v2/sync/pull"),a,null,200).path("records").size()).isEqualTo(1);
  var update=op(id,"UPDATE","1");((ObjectNode)update.path("payload")).put("title","iOS edit");push(a,update,200);
  push(a,op(id,"UPDATE","1"),409);
  var delta=call(get("/api/v2/sync/pull").param("cursor","1"),a,null,200);assertThat(delta.path("records").get(0).path("payload").path("title").asText()).isEqualTo("iOS edit");
  var remove=op(id,"DELETE","2");push(a,remove,200);push(a,remove,200);
  assertThat(call(get("/api/v2/sync/pull").param("cursor","2"),a,null,200).path("records").get(0).path("deleted").asBoolean()).isTrue();
  push(a,op(id,"CREATE",null),410);push(a,op(id,"UPDATE","2"),410);
  assertThat(push(a,create,200)).isEqualTo(first); // lost ACK replay is stable, pull still carries tombstone
  assertThat(call(get("/api/v2/sync/pull"),a,null,200).path("records").get(0).path("deleted").asBoolean()).isTrue();
 }
 @Test void ownershipAndOperationIdentityCannotBeForged()throws Exception{
  String a=account(),b=account(),id=UUID.randomUUID().toString();var create=op(id,"CREATE",null);push(a,create,200);
  push(b,op(id,"CREATE",null),404);push(b,op(id,"UPDATE","1"),404);push(b,op(id,"DELETE","1"),404);
  call(get("/api/v2/sync/operations/"+create.path("operationId").asText()),b,null,404);
  assertThat(call(get("/api/v2/sync/pull"),b,null,200).path("records").isEmpty()).isTrue();
  ((ObjectNode)create.path("payload")).put("title","tampered");push(a,create,409);
  var forged=op(UUID.randomUUID().toString(),"CREATE",null);forged.put("owner",UUID.randomUUID().toString());push(a,forged,400);
  call(get("/api/v2/sync/pull"),null,null,401);
  call(get("/api/v2/sync/pull").header("X-Expected-Account",UUID.randomUUID().toString()),a,null,401);
 }
 @Test void validationRollsBackAndFutureCursorIsRejected()throws Exception{
  String a=account();var invalid=op(UUID.randomUUID().toString(),"CREATE",null);((ObjectNode)invalid.path("payload")).put("date","invalid");push(a,invalid,400);
  assertThat(call(get("/api/v2/sync/pull"),a,null,200).path("cursor").asText()).isEqualTo("0");
  call(get("/api/v2/sync/pull").param("cursor","1"),a,null,409);
  var timed=op(UUID.randomUUID().toString(),"CREATE",null);var p=(ObjectNode)timed.path("payload");p.put("timeType","TIMED");p.putNull("date");p.put("startAt","2099-12-01T15:00:00Z");p.put("endAt","2099-12-02T01:00:00Z");p.put("zoneId","Asia/Seoul");push(a,timed,200);
 }
 @Test void simultaneousEditsHaveExactlyOneWinner()throws Exception{
  String a=account(),id=UUID.randomUUID().toString();push(a,op(id,"CREATE",null),200);
  var one=op(id,"UPDATE","1");var two=op(id,"UPDATE","1");
  try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
   var start=new java.util.concurrent.CountDownLatch(1);
   java.util.concurrent.Callable<Integer> first=()->{start.await();return mvc.perform(post("/api/v2/sync/push").secure(true).header("Authorization","Bearer "+a).contentType("application/json").content(json.writeValueAsString(one))).andReturn().getResponse().getStatus();};
   java.util.concurrent.Callable<Integer> second=()->{start.await();return mvc.perform(post("/api/v2/sync/push").secure(true).header("Authorization","Bearer "+a).contentType("application/json").content(json.writeValueAsString(two))).andReturn().getResponse().getStatus();};
   var f=pool.submit(first);var g=pool.submit(second);start.countDown();assertThat(java.util.List.of(f.get(),g.get())).containsExactlyInAnyOrder(200,409);
  }
 }
}
