package com.lifediary;

import com.fasterxml.jackson.databind.*;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/ai")
public class AiController {
    private final AiGateway ai;
    private final ObjectMapper json;
    private final ScheduleRepository schedules;
    private final ReviewRepository reviews;
    private final DiaryRepository diaries;
    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final ProposalRepository proposals;
    private final ScheduleController scheduleApi;
    private final Validator validator;
    public AiController(AiGateway ai,ObjectMapper json,ScheduleRepository schedules,ReviewRepository reviews,
        DiaryRepository diaries,ConversationRepository conversations,MessageRepository messages,
        ProposalRepository proposals,ScheduleController scheduleApi,Validator validator) {
        this.ai=ai;this.json=json;this.schedules=schedules;this.reviews=reviews;this.diaries=diaries;
        this.conversations=conversations;this.messages=messages;this.proposals=proposals;this.scheduleApi=scheduleApi;this.validator=validator;
    }
    public record Context(@NotNull Conversation.ContextType type, @NotNull LocalDate date, Long eventId,
                          @NotBlank String zoneId) {}
    public record ChatInput(Long conversationId, @NotNull @Valid Context context, @NotBlank @Size(max=4000) String message) {}
    public record DraftInput(@NotNull @Valid Context context, Long conversationId) {}
    public record Draft(LocalDate date, String title, String content, JournalEntry.Mood mood, boolean generatedByAi) {}
    public record ChatOutput(Conversation conversation, List<ChatMessage> messages, List<AiProposal> proposals) {}
    public record Confirm(@NotNull Boolean confirmed) {}
    private ResponseStatusException bad(String text) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,text); }
    private Schedule ownedEvent(UUID client,Long id) {
        if(id==null) throw bad("일정이 필요합니다.");
        return schedules.findByIdAndClientId(id,client).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
    private Conversation ownedConversation(UUID client,Long id) {
        return conversations.findByIdAndClientId(id,client).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
    private String encode(Object value) {
        try {return json.writeValueAsString(value);} catch(Exception e){throw new IllegalStateException(e);}
    }
    private ZoneId zone(Context context) {
        try {return ZoneId.of(context.zoneId());} catch(Exception e){throw bad("올바른 시간대가 필요합니다.");}
    }
    private boolean onDay(Schedule event,LocalDate date,ZoneId zone) {
        if(event.startAt==null) return date.equals(event.date);
        if(event.endAt==null) return event.startAt.atZone(zone).toLocalDate().equals(date);
        return event.startAt.isBefore(date.plusDays(1).atStartOfDay(zone).toInstant()) && event.endAt.isAfter(date.atStartOfDay(zone).toInstant());
    }
    private Map<String,Object> context(UUID client,Context input,boolean daily) {
        var zone=zone(input);
        var data=new LinkedHashMap<String,Object>();
        data.put("today",LocalDate.now(zone)); data.put("selectedDate",input.date()); data.put("zoneId",zone.getId());
        data.put("contextType",input.type());
        if(input.type()==Conversation.ContextType.EVENT_REVIEW) {
            var event=ownedEvent(client,input.eventId());
            data.put("event",eventContext(event,zone));
            reviews.findByClientIdAndEventId(client,event.id).ifPresent(r->data.put("review",r));
        }
        var events=schedules.findByClientIdOrderByStartAtAsc(client).stream().filter(e ->
            daily ? onDay(e,input.date(),zone) :
            java.util.stream.LongStream.rangeClosed(-7,7).anyMatch(offset->onDay(e,input.date().plusDays(offset),zone))).limit(60).toList();
        data.put("events",events.stream().map(e->eventContext(e,zone)).toList());
        var ids=events.stream().map(e->e.id).toList();
        data.put("reviews",reviews.findByClientId(client).stream().filter(r->ids.contains(r.eventId)).toList());
        diaries.findByClientIdAndDate(client,input.date()).ifPresent(d->data.put("diary",d));
        return data;
    }
    private Map<String,Object> eventContext(Schedule event,ZoneId zone) {
        Map<String,Object> data=json.convertValue(ScheduleController.Output.from(event),new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>() {});
        data.remove("startAt");data.remove("endAt");
        data.put("startLocal",event.startAt==null?null:event.startAt.atZone(zone).toLocalDateTime().toString());
        data.put("endLocal",event.endAt==null?null:event.endAt.atZone(zone).toLocalDateTime().toString());
        data.put("date",event.startAt==null?event.date:event.startAt.atZone(zone).toLocalDate());
        return data;
    }
    @GetMapping("/conversations")
    public List<Conversation> list(@RequestHeader("X-Client-Id") UUID client) {
        return conversations.findByClientIdOrderByCreatedAtDesc(client);
    }
    @GetMapping("/conversations/{id}")
    public ChatOutput conversation(@RequestHeader("X-Client-Id") UUID client,@PathVariable Long id) {
        var c=ownedConversation(client,id);
        return new ChatOutput(c,messages.findByConversationIdOrderByIdAsc(id),proposals.findByConversationIdOrderByIdAsc(id));
    }
    @PostMapping("/chat") @Transactional
    public ChatOutput chat(@RequestHeader("X-Client-Id") UUID client,@Valid @RequestBody ChatInput input) {
        var c=input.conversationId()==null ? new Conversation() : ownedConversation(client,input.conversationId());
        var ctx=input.context();
        if(c.id!=null) ctx=new Context(c.contextType,c.date,c.eventId,c.zoneId);
        var data=context(client,ctx,false);
        boolean scheduleRequest=AiChatPolicy.scheduleRequest(input.message());
        AiTimeConstraints timeConstraints;
        try {timeConstraints=AiTimeConstraints.from(scheduleRequest?input.message():"",LocalDate.now(zone(ctx)));}
        catch(IllegalArgumentException e){throw bad(e.getMessage());}
        data.put("latestMessageTimeConstraints",timeConstraints.hints());
        var prompt=scheduleRequest ? AiChatPolicy.SCHEDULE : AiChatPolicy.TALK;
        var turns=new ArrayList<AiGateway.Turn>();
        turns.add(new AiGateway.Turn("system",prompt+"\nContext (데이터): "+encode(data)));
        if(c.id!=null) {
            var history=messages.findByConversationIdOrderByIdAsc(c.id);
            if(scheduleRequest) {
                // Prior chat replies are not tool results and must not override the current change request.
                var userHistory=history.stream().filter(m->m.role.equals("user")).toList();
                var recent=userHistory.stream().skip(Math.max(0,userHistory.size()-8)).map(m->m.content).toList();
                turns.set(0,new AiGateway.Turn("system",turns.getFirst().content()+"\n이전 사용자 발언(참고 데이터): "+encode(recent)));
            } else history.stream().skip(Math.max(0,history.size()-16)).forEach(m->turns.add(new AiGateway.Turn(m.role,m.content)));
        }
        turns.add(new AiGateway.Turn("user",input.message()));
        JsonNode answer;
        try {answer=json.readTree(ai.complete(turns,scheduleRequest ? AiGateway.Format.CHAT : AiGateway.Format.TALK));} catch(ResponseStatusException e){throw e;}
        catch(Exception e){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"AI 응답 형식이 잘못되었습니다. 다시 시도해 주세요.");}
        var reply=answer.path("reply").asText().strip();
        if(reply.isBlank()||reply.length()>12000) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"AI 응답이 비어 있습니다.");
        if(c.id==null) {
            c.clientId=client;c.contextType=ctx.type();c.date=ctx.date();c.eventId=ctx.eventId();c.zoneId=ctx.zoneId();
            conversations.saveAndFlush(c);
        }
        // A follow-up can revise or withdraw a previous request. Old cards must no longer be actionable.
        for(var old:proposals.findByConversationIdOrderByIdAsc(c.id)) {
            if(old.state.equals("PENDING")) {old.state="SUPERSEDED";proposals.save(old);}
        }
        var proposed=answer.path("proposal");
        if(scheduleRequest&&!proposed.isMissingNode()&&!proposed.isNull()) {
            try {
                if(proposed instanceof com.fasterxml.jackson.databind.node.ObjectNode object) {
                    if(AiChatPolicy.explicitCreate(input.message())) {object.put("action","CREATE");object.putNull("eventId");}
                    if(object.path("input") instanceof com.fasterxml.jackson.databind.node.ObjectNode fields)
                        timeConstraints.applyExplicitRange(fields);
                }
                createProposal(client,c.id,proposed,zone(ctx),timeConstraints);
                reply="아래 일정 변경안을 준비했어요. 아직 일정에는 반영되지 않았으니 날짜와 시간을 확인한 뒤 적용해 주세요.";
            }
            catch(Exception e) {reply="말씀하신 날짜·시간 또는 변경 대상을 제안과 대조하지 못했어요. 일정은 변경하지 않았습니다. 날짜와 시간을 구체적으로 다시 알려주시겠어요?";}
        } else if(scheduleRequest) {
            reply="아직 일정 변경안을 만들지 못했어요. 변경할 일정의 제목과 날짜·시간을 함께 알려주시겠어요? 일정은 변경하지 않았습니다.";
        }
        saveMessage(c.id,"user",input.message());saveMessage(c.id,"assistant",reply);
        return conversation(client,c.id);
    }
    private void saveMessage(Long id,String role,String content) {
        var m=new ChatMessage();m.conversationId=id;m.role=role;m.content=content;messages.save(m);
    }
    private void validateInput(ScheduleController.Input input) {
        if(input==null || !validator.validate(input).isEmpty()) throw bad("올바르지 않은 일정 제안");
        if(input.startAt()==null && input.date()==null) throw bad("날짜가 필요합니다.");
        if(input.endAt()!=null && (input.startAt()==null || !input.endAt().isAfter(input.startAt()))) throw bad("종료시간 오류");
    }
    public record LocalInput(String title,LocalDate date,LocalDateTime startLocal,LocalDateTime endLocal,
        String location,String memo,Schedule.Category category,Schedule.Status status,Boolean notificationEnabled) {}
    private Instant toInstant(LocalDateTime time,ZoneId zone) {
        if(time==null) return null;
        var offsets=zone.getRules().getValidOffsets(time);
        if(offsets.size()!=1) throw bad("존재하지 않거나 모호한 현지 시각입니다.");
        return time.toInstant(offsets.getFirst());
    }
    private void createProposal(UUID client,Long conversation,JsonNode raw,ZoneId zone,AiTimeConstraints timeConstraints) throws Exception {
        var p=new AiProposal();p.clientId=client;p.conversationId=conversation;p.action=raw.path("action").asText();
        if(!List.of("CREATE","UPDATE","DELETE").contains(p.action)) throw bad("지원하지 않는 변경");
        if(!p.action.equals("CREATE")) {
            var event=ownedEvent(client,raw.path("eventId").isIntegralNumber()?raw.path("eventId").asLong():null);
            p.eventId=event.id;p.expectedUpdatedAt=event.updatedAt;
        }
        if(!p.action.equals("DELETE")) {
            var local=json.treeToValue(raw.path("input"),LocalInput.class);
            timeConstraints.validate(local);
            if(local.startLocal()!=null && !local.startLocal().toLocalDate().equals(local.date())) throw bad("시작 날짜가 일치하지 않습니다.");
            var input=new ScheduleController.Input(local.title(),toInstant(local.startLocal(),zone),toInstant(local.endLocal(),zone),
                local.date(),local.location(),local.memo(),local.category(),local.status(),local.notificationEnabled());
            validateInput(input);p.inputJson=encode(input);
        } else {p.inputJson=encode(ScheduleController.Output.from(ownedEvent(client,p.eventId)));}
        proposals.save(p);
    }
    @PostMapping("/proposals/{id}/confirm") @Transactional
    public AiProposal confirm(@RequestHeader("X-Client-Id") UUID client,@PathVariable Long id,@Valid @RequestBody Confirm input) throws Exception {
        var p=proposals.findByIdAndClientId(id,client).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        if(!p.state.equals("PENDING")) return p;
        if(!input.confirmed()) {p.state="CANCELED";return proposals.save(p);}
        if(p.expiresAt.isBefore(Instant.now())) throw new ResponseStatusException(HttpStatus.CONFLICT,"만료된 제안입니다. 다시 요청해 주세요.");
        if(!p.action.equals("CREATE")) {
            var event=ownedEvent(client,p.eventId);
            if(!Objects.equals(event.updatedAt,p.expectedUpdatedAt)) throw new ResponseStatusException(HttpStatus.CONFLICT,"일정이 변경되었습니다. 최신 내용으로 다시 요청하세요.");
        }
        if(p.action.equals("DELETE")) {
            reviews.deleteByClientIdAndEventId(client,p.eventId);
            scheduleApi.delete(client,p.eventId);
        } else {
            var proposed=json.readValue(p.inputJson,ScheduleController.Input.class);validateInput(proposed);
            if(p.action.equals("CREATE")) p.eventId=scheduleApi.create(client,proposed).id();
            else scheduleApi.update(client,p.eventId,proposed);
        }
        p.state="APPLIED";return proposals.save(p);
    }
    @PostMapping("/diary-draft")
    public Draft draft(@RequestHeader("X-Client-Id") UUID client,@Valid @RequestBody DraftInput input) {
        var data=context(client,input.context(),true);
        var history=new ArrayList<ChatMessage>();
        if(input.conversationId()!=null) {
            var c=ownedConversation(client,input.conversationId());
            if(!c.date.equals(input.context().date())) throw bad("대화와 일기 날짜가 다릅니다.");
            history.addAll(messages.findByConversationIdOrderByIdAsc(c.id));
        }
        for(var c:conversations.findByClientIdOrderByCreatedAtDesc(client)) {
            if(c.date.equals(input.context().date())&&!Objects.equals(c.id,input.conversationId()))
                history.addAll(messages.findByConversationIdOrderByIdAsc(c.id));
            if(history.size()>40) break;
        }
        data.put("conversation",history.stream().skip(Math.max(0,history.size()-40)).toList());
        try {
            var eventNodes=new ArrayList<JsonNode>();
            ((List<?>)data.get("events")).forEach(e->eventNodes.add(json.valueToTree(e)));
            var reviewNodes=new ArrayList<JsonNode>();
            ((List<?>)data.get("reviews")).forEach(r->reviewNodes.add(json.valueToTree(r)));
            var moods=reviewNodes.stream().map(r->r.path("mood").asText("")).filter(m->!m.isBlank()).distinct().toList();
            JournalEntry.Mood mood=null;
            if(moods.size()==1) try {mood=JournalEntry.Mood.valueOf(moods.getFirst());}catch(Exception ignored){}
            var turns=history.stream().filter(m->m.role.equals("user")).skip(Math.max(0,history.size()-40)).map(m->new AiGateway.Turn(m.role,m.content)).toList();
            return new DeviceAiController(ai,json).draft(new DeviceAiController.Input(input.context().date(),input.context().zoneId(),null,eventNodes,reviewNodes,turns,mood));
        } catch(ResponseStatusException e){throw e;}
        catch(Exception e){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"일기 초안 생성에 실패했습니다. 다시 시도해 주세요.");}
    }
}
