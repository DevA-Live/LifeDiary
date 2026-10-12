package com.lifediary;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DeviceAiTest {
    @Test void focusedEventAndSavedDiaryAreInModelContext() throws Exception {
        var event=json.readTree("{\"id\":42,\"title\":\"테니스\",\"startAt\":\"2026-09-18T07:00:00Z\"}");
        var diary=json.readTree("{\"date\":\"2026-09-18\",\"content\":\"원래 일기\"}");
        var c=new DeviceAiController((turns,format)->{
            var system=turns.getFirst().content();
            assertTrue(system.contains("EVENT_REVIEW"));assertTrue(system.contains("원래 일기"));
            assertTrue(system.contains("2026-09-18T16:00"));assertTrue(system.contains("\"event\""));
            return "{\"reply\":\"기록을 확인했어요.\"}";
        },json);
        c.chat(new DeviceAiController.Input(LocalDate.of(2026,9,18),"Asia/Seoul","좋았어요",List.of(event),List.of(),List.of(),JournalEntry.Mood.POSITIVE,"EVENT_REVIEW",42L,diary));
    }
    @Test void scheduleHistoryRetainsLatestUsersAfterFiltering() throws Exception {
        var history=new ArrayList<AiGateway.Turn>();
        for(int n=0;n<20;n++){history.add(new AiGateway.Turn("user","기록 "+n));history.add(new AiGateway.Turn("assistant","응답"));}
        var c=new DeviceAiController((turns,format)->{
            assertTrue(turns.stream().anyMatch(t->t.content().equals("기록 19")));
            assertFalse(turns.stream().anyMatch(t->t.content().equals("기록 0")));
            return "{\"reply\":\"확인해 주세요\",\"proposal\":null}";
        },json);
        c.chat(input("일정 추가해줘",history));
    }
    @Test void savedDiaryIsEvidenceAndRemainsGrounded() throws Exception {
        var diary=json.readTree("{\"date\":\"2026-09-18\",\"content\":\"테니스에서 긴 랠리를 했다.\"}");
        var c=new DeviceAiController((turns,format)->"{\"title\":\"상상한 제목\",\"content\":\"여행했다.\",\"mood\":\"NEGATIVE\"}",json);
        var d=c.draft(new DeviceAiController.Input(LocalDate.of(2026,9,18),"Asia/Seoul",null,List.of(),List.of(),List.of(),null,"DIARY",null,diary));
        assertEquals("테니스에서 긴 랠리를 했다.",d.content());assertNull(d.mood());
    }
    @Test void invalidScheduleTimeReturnsHelpful400WithoutCallingAi() {
        var c=new DeviceAiController((turns,format)->{fail("invalid time must not reach AI");return "";},json);
        var error=assertThrows(ResponseStatusException.class,()->c.chat(input("내일 10-10시 테니스 추가해줘",List.of())));
        assertEquals(400,error.getStatusCode().value());
        assertTrue(error.getReason().contains("시작과 종료"));
    }
    final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    DeviceAiController.Input input(String message,List<AiGateway.Turn> history) {
        return new DeviceAiController.Input(LocalDate.of(2026,9,18),"Asia/Seoul",message,List.of(),List.of(),history,null);
    }
    @Test void emptyOrAssistantOnlyEvidenceNeverCallsModel() {
        var c=new DeviceAiController((turns,format)->{fail("Empty records must not reach AI");return "";},json);
        assertThrows(ResponseStatusException.class,()->c.draft(input(null,List.of())));
        assertThrows(ResponseStatusException.class,()->c.draft(input(null,List.of(new AiGateway.Turn("assistant","오늘 여행을 했군요.")))));
    }
    @Test void unsupportedNarrativeAndMoodAreDiscarded() throws Exception {
        var c=new DeviceAiController((turns,format)->"{\"title\":\"불안한 날\",\"content\":\"피자가 짜서 거의 안 먹었다. 우울했다.\",\"mood\":\"NEGATIVE\"}",json);
        var d=c.draft(input(null,List.of(new AiGateway.Turn("user","빵 세 개를 전부 먹었다."))));
        assertEquals("빵 세 개를 전부 먹었다.",d.content());assertNull(d.mood());assertEquals("2026-09-18의 기록",d.title());
    }
    @Test void dateOnlyRequestStillProducesUsableProposalWhenModelAsksForTime() throws Exception {
        var c=new DeviceAiController((turns,format)->"{\"reply\":\"시간을 알려주세요\",\"proposal\":null}",json);
        var a=c.chat(input("9/21까지 1984 분석 공유 일정 추가해줘. 시간은 미정",List.of()));
        assertEquals(LocalDate.now(ZoneId.of("Asia/Seoul")).getYear()+"-09-21",a.at("/proposal/input/date").asText());
        assertTrue(a.at("/proposal/input/startAt").isNull());assertEquals("CREATE",a.at("/proposal/action").asText());
    }
    @Test void relativeDateIsCorrectedWithoutRequiringTimes() {
        var constraints=AiTimeConstraints.from("다음주 월요일까지 과제 일정 추가해줘",LocalDate.of(2026,9,20));
        var fields=json.createObjectNode().put("date","2026-09-28").put("startLocal","10:00").put("endLocal","11:00");
        constraints.applyExplicitRange(fields);
        assertEquals("2026-09-21",fields.path("date").asText());assertTrue(fields.path("startLocal").isNull());
    }
}
