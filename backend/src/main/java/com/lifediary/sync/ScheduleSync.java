package com.lifediary.sync;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.lifediary.auth.AuthModels;
import jakarta.persistence.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.*;
import java.time.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
@Service
public class ScheduleSync {
 @PersistenceContext EntityManager em; private final ObjectMapper json;
 public ScheduleSync(ObjectMapper json){this.json=json;}
 void fail(int code,String message){throw new ResponseStatusException(HttpStatus.valueOf(code),message);}
 UUID uuid(JsonNode n){try{String s=n.asText();UUID id=UUID.fromString(s);if(!id.toString().equals(s))throw new Exception();return id;}catch(Exception e){fail(400,"UUID_REQUIRED");return null;}}
 long number(String s){try{if(!s.matches("0|[1-9][0-9]*"))throw new Exception();return Long.parseLong(s);}catch(Exception e){fail(400,"INVALID_REVISION");return 0;}}
 void keys(JsonNode n,Set<String> allowed){if(!n.isObject())fail(400,"OBJECT_REQUIRED");n.fieldNames().forEachRemaining(k->{if(!allowed.contains(k))fail(400,"UNKNOWN_FIELD");});}
 JsonNode sorted(JsonNode node){if(node.isObject()){ObjectNode out=json.createObjectNode();var names=new ArrayList<String>();node.fieldNames().forEachRemaining(names::add);Collections.sort(names);names.forEach(k->out.set(k,sorted(node.get(k))));return out;}return node;}
 String encode(Object n){try{return json.writeValueAsString(n);}catch(Exception e){throw new IllegalStateException(e);}}
 JsonNode decode(String n){try{return json.readTree(n);}catch(Exception e){throw new IllegalStateException(e);}}
 String digest(JsonNode node){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encode(sorted(node)).getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
 SyncModels.Clock lock(UUID owner){if(em.find(AuthModels.Account.class,owner,LockModeType.PESSIMISTIC_WRITE)==null)fail(401,"ACCOUNT_REQUIRED");var c=em.find(SyncModels.Clock.class,owner);if(c==null){c=new SyncModels.Clock();c.owner=owner;em.persist(c);}return c;}
 ObjectNode view(SyncModels.Row r){ObjectNode n=json.createObjectNode();n.put("id",r.id.toString());n.put("revision",Long.toString(r.revision));n.put("deleted",r.deleted);n.set("payload",r.deleted?NullNode.instance:decode(r.payload));return n;}
 void payload(JsonNode p){
  var fields=Set.of("title","timeType","date","endDateExclusive","startAt","endAt","zoneId","category","status","memo","location","notificationEnabled");keys(p,fields);for(String f:fields)if(!p.has(f))fail(400,"MISSING_FIELD");
  for(var limit:Map.of("title",200,"memo",4000,"location",300).entrySet()){var n=p.path(limit.getKey());if(!n.isTextual()||n.asText().codePointCount(0,n.asText().length())>limit.getValue())fail(400,"TEXT_LENGTH");}if(p.path("title").asText().isBlank())fail(400,"TITLE_REQUIRED");
  if(!p.path("notificationEnabled").isBoolean()||!Set.of("SCHOOL","WORK","APPOINTMENT","EXERCISE","PERSONAL","OTHER").contains(p.path("category").asText())||!Set.of("UPCOMING","COMPLETED","CANCELED").contains(p.path("status").asText()))fail(400,"INVALID_ENUM");
  try{String type=p.path("timeType").asText();if(type.equals("TIMED")){Instant start=Instant.parse(p.path("startAt").asText());ZoneId.of(p.path("zoneId").asText());if(!p.path("startAt").asText().endsWith("Z"))throw new Exception();if(!p.path("endAt").isNull()&&(!p.path("endAt").asText().endsWith("Z")||!Instant.parse(p.path("endAt").asText()).isAfter(start)))throw new Exception();if(!p.path("endDateExclusive").isNull())throw new Exception();if(!p.path("date").isNull())LocalDate.parse(p.path("date").asText());}
   else{LocalDate date=LocalDate.parse(p.path("date").asText());if(!p.path("startAt").isNull()||!p.path("endAt").isNull()||!p.path("zoneId").isNull())throw new Exception();if(type.equals("ALL_DAY")){if(!LocalDate.parse(p.path("endDateExclusive").asText()).isAfter(date))throw new Exception();}else if(!type.equals("DATE_ONLY")||!p.path("endDateExclusive").isNull())throw new Exception();}
  }catch(Exception e){fail(400,"INVALID_TIME");}
 }
 @Transactional public JsonNode push(UUID owner,JsonNode op){
  keys(op,Set.of("operationId","entityType","entityId","action","baseRevision","payload"));if(!op.path("entityType").asText().equals("SCHEDULE"))fail(400,"ENTITY_UNSUPPORTED");UUID operation=uuid(op.path("operationId")),id=uuid(op.path("entityId"));var clock=lock(owner);String key=owner+":"+operation,hash=digest(op);var previous=em.find(SyncModels.Receipt.class,key);
  if(previous!=null){if(!previous.hash.equals(hash))fail(409,"OPERATION_PAYLOAD_MISMATCH");return decode(previous.result);}
  var row=em.find(SyncModels.Row.class,id);if(row!=null&&!row.owner.equals(owner))fail(404,"NOT_FOUND");String action=op.path("action").asText();
  if(action.equals("CREATE")){if(row!=null)fail(row.deleted?410:409,"ALREADY_EXISTS");if(!op.has("baseRevision")||!op.get("baseRevision").isNull())fail(400,"CREATE_BASE_MUST_BE_NULL");row=new SyncModels.Row();row.id=id;row.owner=owner;em.persist(row);}
  else{if(!Set.of("UPDATE","DELETE").contains(action))fail(400,"ACTION_UNSUPPORTED");if(row==null)fail(404,"NOT_FOUND");if(row.deleted)fail(410,"DELETED");if(!op.path("baseRevision").isTextual()||number(op.path("baseRevision").asText())!=row.revision)fail(409,"REVISION_CONFLICT");}
  if(action.equals("DELETE")){if(!op.has("payload")||!op.get("payload").isNull())fail(400,"DELETE_PAYLOAD_MUST_BE_NULL");row.deleted=true;row.payload=null;}else{payload(op.path("payload"));row.payload=encode(op.get("payload"));}
  row.revision=++clock.value;var result=json.createObjectNode();result.put("operationId",operation.toString());result.set("record",view(row));result.put("cursor",Long.toString(clock.value));var receipt=new SyncModels.Receipt();receipt.id=key;receipt.hash=hash;receipt.result=encode(result);em.persist(receipt);return result;
 }
 @Transactional public JsonNode pull(UUID owner,String cursor){var clock=lock(owner);long since=number(cursor);if(since>clock.value)fail(409,"CURSOR_RESET_REQUIRED");var rows=em.createQuery("select r from SyncSchedule r where r.owner=:owner and r.revision>:revision order by r.revision",SyncModels.Row.class).setParameter("owner",owner).setParameter("revision",since).getResultList();var result=json.createObjectNode();var array=result.putArray("records");rows.forEach(r->array.add(view(r)));result.put("cursor",Long.toString(clock.value));return result;}
 @Transactional(readOnly=true) public JsonNode receipt(UUID owner,UUID id){var r=em.find(SyncModels.Receipt.class,owner+":"+id);if(r==null)fail(404,"NOT_FOUND");return decode(r.result);}
}
