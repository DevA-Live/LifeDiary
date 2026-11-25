package com.lifediary;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import java.util.UUID;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:diary;MODE=MySQL;DB_CLOSE_DELAY=-1", "spring.datasource.username=sa", "spring.datasource.password=", "spring.jpa.hibernate.ddl-auto=create-drop"})
// Domain regression only. AuthIntegrationTest exercises the real security filter chain.
@AutoConfigureMockMvc(addFilters=false)
class ScheduleApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private final String input = "{\"title\":\"Study\",\"startAt\":\"2026-09-12T09:00:00Z\",\"endAt\":\"2026-09-12T10:00:00Z\"}";
    @Test void crudAndClientIsolation() throws Exception {
        var client = UUID.randomUUID().toString(); var other = UUID.randomUUID().toString();
        var body = mvc.perform(post("/api/schedules").header("X-Client-Id", client).contentType("application/json").content(input))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var id = json.readTree(body).get("id").asLong();
        mvc.perform(get("/api/schedules").header("X-Client-Id", client)).andExpect(jsonPath("$[0].title").value("Study"));
        mvc.perform(get("/api/schedules").header("X-Client-Id", other)).andExpect(content().json("[]"));
        mvc.perform(put("/api/schedules/" + id).header("X-Client-Id", other).contentType("application/json").content(input)).andExpect(status().isNotFound());
        mvc.perform(delete("/api/schedules/" + id).header("X-Client-Id", other)).andExpect(status().isNotFound());
        mvc.perform(put("/api/schedules/" + id).header("X-Client-Id", client).contentType("application/json").content(input.replace("Study", "Updated"))).andExpect(jsonPath("$.title").value("Updated"));
        mvc.perform(delete("/api/schedules/" + id).header("X-Client-Id", client)).andExpect(status().isNoContent());
        mvc.perform(get("/api/schedules").header("X-Client-Id", client)).andExpect(content().json("[]"));
    }
    @Test void rejectsInvalidInputs() throws Exception {
        var client = UUID.randomUUID().toString();
        for (var invalid : new String[]{input.replace("Study", " "), input.replace("10:00", "08:00"), "{}", input.replace("Study", "a".repeat(201))}) {
            mvc.perform(post("/api/schedules").header("X-Client-Id", client).contentType("application/json").content(invalid)).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/schedules")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/schedules").header("X-Client-Id", "invalid")).andExpect(status().isBadRequest());
    }
    @Test void dateOnlyDetailMetadataAndOptionalTimes() throws Exception {
        var client = UUID.randomUUID().toString();
        var payload = "{\"title\":\"날짜 일정\",\"date\":\"2026-10-04\",\"location\":\"서울\",\"memo\":\"메모\",\"category\":\"EXERCISE\",\"status\":\"COMPLETED\",\"notificationEnabled\":true}";
        var body = mvc.perform(post("/api/schedules").header("X-Client-Id", client).contentType("application/json").content(payload))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.startAt").isEmpty()).andExpect(jsonPath("$.date").value("2026-10-04")).andReturn().getResponse().getContentAsString();
        var id = json.readTree(body).get("id").asLong();
        mvc.perform(get("/api/schedules/" + id).header("X-Client-Id", client)).andExpect(jsonPath("$.location").value("서울")).andExpect(jsonPath("$.status").value("COMPLETED")).andExpect(jsonPath("$.createdAt").isNotEmpty());
        mvc.perform(get("/api/schedules/" + id).header("X-Client-Id", UUID.randomUUID().toString())).andExpect(status().isNotFound());
        mvc.perform(put("/api/schedules/" + id).header("X-Client-Id", client).contentType("application/json").content("{\"title\":\"시작만\",\"startAt\":\"2026-10-04T09:00:00Z\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.endAt").isEmpty());
        mvc.perform(put("/api/schedules/" + id).header("X-Client-Id", client).contentType("application/json").content(payload)).andExpect(status().isOk()).andExpect(jsonPath("$.startAt").isEmpty());
        for (var bad : new String[]{"{\"title\":\"no date\"}", "{\"title\":\"end only\",\"date\":\"2026-10-04\",\"endAt\":\"2026-10-04T10:00:00Z\"}", payload.replace("EXERCISE", "INVALID"), payload.replace("2026-10-04", "2026-02-30")}) {
            mvc.perform(post("/api/schedules").header("X-Client-Id", client).contentType("application/json").content(bad)).andExpect(status().isBadRequest());
        }
    }
}
