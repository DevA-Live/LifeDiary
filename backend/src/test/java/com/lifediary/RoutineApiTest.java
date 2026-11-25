package com.lifediary;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:routines;MODE=MySQL;DB_CLOSE_DELAY=-1","spring.datasource.username=sa","spring.datasource.password=","spring.jpa.hibernate.ddl-auto=create-drop"})
// Domain regression only. AuthIntegrationTest exercises the real security filter chain.
@AutoConfigureMockMvc(addFilters=false)
class RoutineApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    String client=UUID.randomUUID().toString();
    String body(String title,int start,int end) throws Exception {
        var first=LocalDate.now(ZoneId.of("Asia/Seoul")).plusWeeks(1).with(java.time.temporal.TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
        return json.writeValueAsString(new RoutineController.Input(title,5,start,end,first,first.plusDays(13),"Asia/Seoul","학교","",Schedule.Category.SCHOOL,false));
    }
    JsonNode events() throws Exception {return json.readTree(mvc.perform(get("/api/schedules").header("X-Client-Id",client)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
    @Test void repeatsPersistsUpdatesWithoutDuplicatesAndDeletesFuture() throws Exception {
        var response=mvc.perform(post("/api/routines").header("X-Client-Id",client).contentType("application/json").content(body("수업",540,600))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var id=json.readTree(response).path("id").asLong();assertEquals(4,events().size());
        for(var event:events()) {assertEquals(0,Instant.parse(event.path("startAt").asText()).atZone(ZoneOffset.UTC).getHour());assertTrue(Set.of(1,3).contains(LocalDate.parse(event.path("date").asText()).getDayOfWeek().getValue()));}
        mvc.perform(get("/api/routines").header("X-Client-Id",UUID.randomUUID())).andExpect(content().json("[]"));
        mvc.perform(delete("/api/routines/"+id).header("X-Client-Id",UUID.randomUUID())).andExpect(status().isNotFound());
        for(int i=0;i<2;i++) mvc.perform(put("/api/routines/"+id).header("X-Client-Id",client).contentType("application/json").content(body("수업 변경",600,660))).andExpect(status().isOk());
        assertEquals(4,events().size());assertEquals("수업 변경",events().get(0).path("title").asText());
        mvc.perform(delete("/api/routines/"+id).header("X-Client-Id",client)).andExpect(status().isNoContent());assertEquals(0,events().size());
    }
    @Test void invalidRangeDoesNotCreateAnythingAndReviewedOccurrenceSurvives() throws Exception {
        mvc.perform(post("/api/routines").header("X-Client-Id",client).contentType("application/json").content(body("오류",600,540))).andExpect(status().isBadRequest());assertEquals(0,events().size());
        var result=mvc.perform(post("/api/routines").header("X-Client-Id",client).contentType("application/json").content(body("보존",540,600))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id=json.readTree(result).path("id").asLong(),eventId=events().get(0).path("id").asLong();
        mvc.perform(put("/api/schedules/"+eventId+"/review").header("X-Client-Id",client).contentType("application/json").content("{\"mood\":\"NEUTRAL\",\"quickMemo\":\"보존 기록\"}")).andExpect(status().isOk());
        mvc.perform(put("/api/routines/"+id).header("X-Client-Id",client).contentType("application/json").content(body("수정",600,660))).andExpect(status().isOk());assertEquals(4,events().size());
        mvc.perform(delete("/api/routines/"+id).header("X-Client-Id",client)).andExpect(status().isNoContent());assertEquals(1,events().size());
        mvc.perform(get("/api/schedules/"+eventId+"/review").header("X-Client-Id",client)).andExpect(jsonPath("$.review.quickMemo").value("보존 기록"));
    }
}
