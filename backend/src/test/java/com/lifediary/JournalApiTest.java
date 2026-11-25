package com.lifediary;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:journal;MODE=MySQL;DB_CLOSE_DELAY=-1","spring.datasource.username=sa","spring.datasource.password=","spring.jpa.hibernate.ddl-auto=create-drop"})
// Domain regression only. AuthIntegrationTest exercises the real security filter chain.
@AutoConfigureMockMvc(addFilters=false)
class JournalApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean AiGateway ai;
    private String client=UUID.randomUUID().toString();
    private String other=UUID.randomUUID().toString();
    private String context="\"context\":{\"type\":\"CALENDAR\",\"date\":\"2026-09-16\",\"zoneId\":\"Asia/Seoul\"}";
    private String schedule="{\"title\":\"테니스\",\"date\":\"2026-09-16\",\"startAt\":\"2026-09-16T09:00:00Z\",\"endAt\":\"2026-09-16T10:00:00Z\"}";
    private long event() throws Exception {
        return json.readTree(mvc.perform(post("/api/schedules").header("X-Client-Id",client).contentType("application/json").content(schedule))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
    }
    @Test void reviewDiaryPersistenceAndIsolationWithoutAi() throws Exception {
        var id=event();var path="/api/schedules/"+id+"/review";
        mvc.perform(put(path).header("X-Client-Id",client).contentType("application/json").content("{\"mood\":\"POSITIVE\",\"quickMemo\":\"서브 연습\"}")).andExpect(status().isOk());
        mvc.perform(get(path).header("X-Client-Id",client)).andExpect(jsonPath("$.review.quickMemo").value("서브 연습"));
        mvc.perform(get(path).header("X-Client-Id",other)).andExpect(status().isNotFound());
        mvc.perform(put(path).header("X-Client-Id",client).contentType("application/json").content("{\"quickMemo\":\"test\"}")).andExpect(status().isBadRequest());
        var diary="/api/diaries/2026-09-16";
        mvc.perform(put(diary).header("X-Client-Id",client).contentType("application/json").content("{\"title\":\"테니스 기록\",\"content\":\"오늘 서브를 연습했다.\",\"mood\":\"POSITIVE\"}")).andExpect(status().isOk());
        mvc.perform(get(diary).header("X-Client-Id",other)).andExpect(status().isNotFound());
        mvc.perform(get("/api/diaries?q=서브").header("X-Client-Id",client)).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(delete(diary).header("X-Client-Id",other)).andExpect(status().isNotFound());
        mvc.perform(delete(diary).header("X-Client-Id",client)).andExpect(status().isNoContent());
        verifyNoInteractions(ai);
    }
    @Test void aiProposalRequiresConfirmationAndDraftNeverAutoSaves() throws Exception {
        var answer="{\"reply\":\"확인해 주세요\",\"proposal\":{\"action\":\"CREATE\",\"input\":"+schedule.replace("startAt", "startLocal").replace("endAt", "endLocal").replace("09:00:00Z", "18:00:00").replace("10:00:00Z", "19:00:00")+"}}";
        when(ai.complete(anyList(),eq(AiGateway.Format.CHAT))).thenReturn(answer);
        var response=json.readTree(mvc.perform(post("/api/ai/chat").header("X-Client-Id",client).contentType("application/json")
            .content("{"+context+",\"message\":\"테니스 추가해줘\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        var conversation=response.get("conversation").get("id").asLong();var proposal=response.get("proposals").get(0).get("id").asLong();
        mvc.perform(get("/api/schedules").header("X-Client-Id",client)).andExpect(content().json("[]"));
        mvc.perform(get("/api/ai/conversations/"+conversation).header("X-Client-Id",other)).andExpect(status().isNotFound());
        mvc.perform(post("/api/ai/proposals/"+proposal+"/confirm").header("X-Client-Id",other).contentType("application/json").content("{\"confirmed\":true}")).andExpect(status().isNotFound());
        for(int i=0;i<2;i++) mvc.perform(post("/api/ai/proposals/"+proposal+"/confirm").header("X-Client-Id",client).contentType("application/json").content("{\"confirmed\":true}")).andExpect(status().isOk());
        mvc.perform(get("/api/schedules").header("X-Client-Id",client)).andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].startAt").value("2026-09-16T09:00:00Z"));
        when(ai.complete(anyList(),eq(AiGateway.Format.TALK))).thenReturn("{\"reply\":\"서브를 연습하셨군요.\"}");
        mvc.perform(post("/api/ai/chat").header("X-Client-Id",client).contentType("application/json")
            .content("{"+context+",\"conversationId\":"+conversation+",\"message\":\"오늘 서브를 연습했다.\"}" )).andExpect(status().isOk());
        when(ai.complete(anyList(),eq(AiGateway.Format.DIARY))).thenReturn("{\"title\":\"연습한 날\",\"content\":\"서브가 아쉬웠다.\",\"mood\":\"NEUTRAL\"}");
        mvc.perform(post("/api/ai/diary-draft").header("X-Client-Id",client).contentType("application/json").content("{"+context+",\"conversationId\":"+conversation+"}")).andExpect(status().isOk()).andExpect(jsonPath("$.generatedByAi").value(true));
        mvc.perform(get("/api/diaries").header("X-Client-Id",client)).andExpect(content().json("[]"));
    }
    @Test void followUpInvalidatesOldProposalEvenWhenAiReturnsNoNewProposal() throws Exception {
        var answer="{\"reply\":\"확인해 주세요\",\"proposal\":{\"action\":\"CREATE\",\"input\":"+schedule.replace("startAt", "startLocal").replace("endAt", "endLocal").replace("09:00:00Z", "18:00:00").replace("10:00:00Z", "19:00:00")+"}}";
        when(ai.complete(anyList(),eq(AiGateway.Format.CHAT))).thenReturn(answer);
        var result=json.readTree(mvc.perform(post("/api/ai/chat").header("X-Client-Id",client).contentType("application/json")
            .content("{"+context+",\"message\":\"테니스 등록해줘\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long conversation=result.path("conversation").path("id").asLong(), proposal=result.path("proposals").get(0).path("id").asLong();
        when(ai.complete(anyList(),eq(AiGateway.Format.TALK))).thenReturn("{\"reply\":\"일요일에 만나실 예정이군요.\",\"proposal\":null}");
        mvc.perform(post("/api/ai/chat").header("X-Client-Id",client).contentType("application/json")
            .content("{"+context+",\"conversationId\":"+conversation+",\"message\":\"다음 일정은 이번주 일요일 16-18시가 될거같아!\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.proposals[0].state").value("SUPERSEDED"));
        mvc.perform(post("/api/ai/proposals/"+proposal+"/confirm").header("X-Client-Id",client).contentType("application/json").content("{\"confirmed\":true}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("SUPERSEDED"));
        mvc.perform(get("/api/schedules").header("X-Client-Id",client)).andExpect(content().json("[]"));
    }
    @Test void staleUpdateAndForeignEventProposalsCannotMutateSchedules() throws Exception {
        var id=event();
        when(ai.complete(anyList(),eq(AiGateway.Format.CHAT))).thenReturn("{\"reply\":\"수정 제안\",\"proposal\":{\"action\":\"UPDATE\",\"eventId\":"+id+",\"input\":"+schedule.replace("startAt", "startLocal").replace("endAt", "endLocal").replace("09:00:00Z", "18:00:00").replace("10:00:00Z", "19:00:00")+"}}");
        var result=json.readTree(mvc.perform(post("/api/ai/chat").header("X-Client-Id",client).contentType("application/json").content("{"+context+",\"message\":\"수정해줘\"}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        var proposal=result.get("proposals").get(0).get("id").asLong();
        mvc.perform(put("/api/schedules/"+id).header("X-Client-Id",client).contentType("application/json").content(schedule.replace("테니스","변경된 제목"))).andExpect(status().isOk());
        mvc.perform(post("/api/ai/proposals/"+proposal+"/confirm").header("X-Client-Id",client).contentType("application/json").content("{\"confirmed\":true}")).andExpect(status().isConflict());
        mvc.perform(post("/api/ai/chat").header("X-Client-Id",other).contentType("application/json").content("{"+context+",\"message\":\"수정해줘\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.proposals.length()").value(0));
        mvc.perform(get("/api/schedules/"+id).header("X-Client-Id",client)).andExpect(jsonPath("$.title").value("변경된 제목"));
    }
}
