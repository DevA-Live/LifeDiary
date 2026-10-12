package com.lifediary;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.time.*;
import java.util.*;

/** Stateless AI for device-owned records. No server schedule/diary mutations. */
@RestController @RequestMapping("/api/ai/device")
public class DeviceAiController {
    private final AiGateway ai; private final ObjectMapper json;
    public DeviceAiController(AiGateway ai,ObjectMapper json){this.ai=ai;this.json=json;}
    public record Input(@NotNull LocalDate date,@NotBlank String zoneId,@Size(max=4000) String message,
        @NotNull @Size(max=60) List<JsonNode> events,@NotNull @Size(max=60) List<JsonNode> reviews,
        @NotNull @Size(max=40) List<AiGateway.Turn> history,JournalEntry.Mood confirmedMood,
        String contextType,Long eventId,JsonNode diary) {
        public Input(LocalDate date,String zoneId,String message,List<JsonNode> events,List<JsonNode> reviews,List<AiGateway.Turn> history,JournalEntry.Mood mood) {
            this(date,zoneId,message,events,reviews,history,mood,"GENERAL",null,null);
        }
    }
    private String encode(Object value) throws Exception {return json.writeValueAsString(value);}
    private ZoneId zone(Input i){try{return ZoneId.of(i.zoneId());}catch(Exception e){throw bad("시간대를 확인하세요.");}}
    private ResponseStatusException bad(String s){return new ResponseStatusException(HttpStatus.BAD_REQUEST,s);}
    private void limits(Input i) throws Exception {if(encode(i).length()>100000)throw bad("한 번에 전달할 기록이 너무 많습니다.");}
    @PostMapping("/chat")
    public JsonNode chat(@Valid @RequestBody Input i) throws Exception {
        limits(i);if(i.message()==null||i.message().isBlank())throw bad("메시지를 입력하세요.");
        var zone=zone(i);var today=LocalDate.now(zone);boolean change=AiChatPolicy.scheduleRequest(i.message());
        AiTimeConstraints constraints;
        try {constraints=AiTimeConstraints.from(change?i.message():"",today);}
        catch(IllegalArgumentException e){throw bad(e.getMessage());}
        var context=new LinkedHashMap<String,Object>();context.put("today",today);context.put("selectedDate",i.date());context.put("zoneId",zone.getId());
        var events=new ArrayList<JsonNode>();
        for(var event:i.events()) {
            var local=event.deepCopy();
            if(local instanceof ObjectNode fields) for(var key:List.of("startAt","endAt")) {
                if(fields.hasNonNull(key)) fields.put(key.equals("startAt")?"startLocal":"endLocal",Instant.parse(fields.path(key).asText()).atZone(zone).toLocalDateTime().toString());
                fields.remove(key);
            }
            events.add(local);
        }
        context.put("contextType",i.contextType());context.put("eventId",i.eventId());
        if("EVENT_REVIEW".equals(i.contextType())) {
            var event=events.stream().filter(e->Objects.equals(i.eventId(),e.path("id").asLong())).findFirst().orElseThrow(()->bad("대화할 일정을 찾을 수 없습니다."));
            context.put("event",event);
        }
        if(i.diary()!=null&&!i.diary().isNull()) {
            if(!i.date().toString().equals(i.diary().path("date").asText()))throw bad("일기 날짜가 일치하지 않습니다.");
            context.put("diary",i.diary());
        }
        context.put("confirmedMood",i.confirmedMood());
        context.put("events",events);context.put("reviews",i.reviews());context.put("latestMessageTimeConstraints",constraints.hints());
        var turns=new ArrayList<AiGateway.Turn>();
        turns.add(new AiGateway.Turn("system",(change?AiChatPolicy.SCHEDULE:AiChatPolicy.TALK)+"\nContext: "+encode(context)));
        var relevant=i.history().stream().filter(t->t.role().equals("user")||(!change&&t.role().equals("assistant"))).toList();
        relevant.stream().skip(Math.max(0,relevant.size()-16)).forEach(turns::add);
        turns.add(new AiGateway.Turn("user",i.message()));
        var parsed=json.readTree(ai.complete(turns,change?AiGateway.Format.CHAT:AiGateway.Format.TALK));
        if(!(parsed instanceof ObjectNode answer)||!parsed.path("reply").isTextual()||parsed.path("reply").asText().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"AI 응답이 비어 있거나 잘못되었습니다. 다시 시도하세요.");
        if(!change) {
            // Confirm rather than infer an unreported mood. Explicit requests to only listen take priority.
            if(i.confirmedMood()==null&&!i.message().matches("(?s).*(좋았|재밌|즐거|속상|기뻤|슬펐|화났|행복|불안|우울|좋음|보통|아쉬움|질문.*말|그냥 들어).*") )
                answer.put("reply","이야기해 주셔서 고마워요. 그때 기분은 좋음, 보통, 아쉬움 중 어디에 가까웠나요? 다른 말로 표현해 주셔도 좋아요.");
            answer.putNull("proposal");return answer;
        }
        if((answer.path("proposal").isNull()||answer.path("proposal").isMissingNode())&&AiChatPolicy.explicitCreate(i.message())&&constraints.date!=null&&constraints.dateOnly) {
            var p=answer.putObject("proposal");p.put("action","CREATE");p.putNull("eventId");
            var f=p.putObject("input");f.put("title",i.message().replaceAll("(일정\\s*)?(추가|등록)해\\s*줘.*$","").strip());
            f.put("date",constraints.date.toString());f.putNull("startLocal");f.putNull("endLocal");
            f.put("location","");f.put("memo","");f.put("category","OTHER");f.put("status","UPCOMING");f.put("notificationEnabled",false);
        }
        var raw=answer.path("proposal");
        if(raw instanceof ObjectNode p) {
            if(AiChatPolicy.explicitCreate(i.message())){p.put("action","CREATE");p.putNull("eventId");}
            if(!List.of("CREATE","UPDATE","DELETE").contains(p.path("action").asText()))throw bad("일정 변경 종류를 확인하세요.");
            if(!p.path("action").asText().equals("CREATE")&&i.events().stream().noneMatch(e->e.path("id").asLong()==p.path("eventId").asLong()))throw bad("대상 일정을 찾지 못했습니다.");
            if(p.path("input") instanceof ObjectNode fields) {
                constraints.applyExplicitRange(fields);
                var input=json.treeToValue(fields,AiController.LocalInput.class);constraints.validate(input);
                if(input.title()==null||input.title().isBlank()||input.title().length()>200||input.date()==null)throw bad("제목과 날짜를 확인하세요.");
                if(input.startLocal()!=null&&!input.startLocal().toLocalDate().equals(input.date()))throw bad("시작 날짜를 확인하세요.");
                if(input.endLocal()!=null&&(input.startLocal()==null||!input.endLocal().isAfter(input.startLocal())))throw bad("종료 시각을 확인하세요.");
                for(var key:List.of("startLocal","endLocal")) {if(!fields.path(key).isNull()&&!fields.path(key).isMissingNode()) {
                    var t=LocalDateTime.parse(fields.path(key).asText());if(zone.getRules().getValidOffsets(t).size()!=1)throw bad("모호한 현지 시각입니다.");
                    fields.put(key.equals("startLocal")?"startAt":"endAt",t.atZone(zone).toInstant().toString());
                }else fields.putNull(key.equals("startLocal")?"startAt":"endAt");}
                fields.remove(List.of("startLocal","endLocal"));
            }
            answer.put("reply","변경안을 준비했어요. 날짜와 시간을 확인한 뒤 적용해 주세요. 아직 저장하지 않았습니다.");
        }
        return answer;
    }
    @PostMapping("/draft")
    public AiController.Draft draft(@Valid @RequestBody Input i) throws Exception {
        limits(i);zone(i);
        var evidence=new ArrayList<String>();
        if(i.diary()!=null&&!i.diary().isNull()) {
            if(!i.date().toString().equals(i.diary().path("date").asText()))throw bad("일기 날짜가 일치하지 않습니다.");
            var content=i.diary().path("content").asText("").strip();if(!content.isBlank())evidence.add(content);
        }
        i.reviews().forEach(r->{var s=r.path("quickMemo").asText("").strip();if(!s.isBlank())evidence.add(s);});
        i.history().stream().filter(t->t.role().equals("user")&&!AiChatPolicy.scheduleRequest(t.content())&&!t.content().strip().endsWith("?")).forEach(t->evidence.add(t.content().strip()));
        evidence.removeIf(String::isBlank);
        if(evidence.isEmpty())throw bad("일기 근거가 없습니다. 일정 후기를 적거나 오늘 경험을 먼저 이야기해 주세요.");
        // Exact source text is the fallback and the acceptance boundary. No invented narrative or mood survives.
        var prompt="기록을 날짜별 일기 초안으로 정리하세요. content는 제공된 기록의 원문을 그대로 선택해 빈 줄로 연결하세요. 문장 수정·추가·감정 추측 금지. title도 기록에서 그대로 가져온 짧은 구절로 쓰세요. mood는 null. JSON만 출력하세요.";
        var answer=json.readTree(ai.complete(List.of(new AiGateway.Turn("system",prompt),new AiGateway.Turn("user",encode(evidence))),AiGateway.Format.DIARY));
        var proposed=answer.path("content").asText("").strip();
        var chunks=proposed.split("\\R\\s*\\R");
        boolean grounded=!proposed.isBlank()&&Arrays.stream(chunks).allMatch(s->evidence.contains(s.strip()));
        var content=grounded?proposed:String.join("\n\n",evidence);
        if(content.length()>12000)throw bad("기록이 너무 깁니다. 날짜별 기록을 줄여 주세요.");
        var title=answer.path("title").asText("").strip();
        final String candidate=title;
        if(title.isBlank()||title.length()>60||evidence.stream().noneMatch(s->s.contains(candidate)))title=i.date()+"의 기록";
        return new AiController.Draft(i.date(),title,content,i.confirmedMood(),true);
    }
}
