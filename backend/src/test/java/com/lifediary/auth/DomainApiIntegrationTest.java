package com.lifediary.auth;

import com.fasterxml.jackson.databind.*;
import com.lifediary.AiGateway;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:p2_domain;MODE=MySQL;DB_CLOSE_DELAY=-1","spring.datasource.username=sa","spring.datasource.password=","spring.jpa.hibernate.ddl-auto=create-drop"})
@AutoConfigureMockMvc
class DomainApiIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper json; @Autowired JdbcTemplate jdbc;
    @MockBean AuthMail mail; @MockBean AiGateway ai;
    final Map<String,String> delivered=new ConcurrentHashMap<>();
    @BeforeEach void setup(){
        jdbc.update("delete from auth_rate");
        doAnswer(i->{delivered.put(i.getArgument(0)+":"+i.getArgument(1),i.getArgument(2));return null;}).when(mail).deliver(anyString(),anyString(),anyString());
        when(ai.complete(anyList(),any())).thenAnswer(i->new SyntheticDomainAi().complete(i.getArgument(0),i.getArgument(1)));
    }
    JsonNode call(MockHttpServletRequestBuilder r,String token,Object body,int status)throws Exception {
        r.secure(true);if(token!=null)r.header("Authorization","Bearer "+token);
        if(body!=null)r.contentType("application/json").content(json.writeValueAsString(body));
        var result=mvc.perform(r).andExpect(status().is(status)).andReturn().getResponse().getContentAsString();
        return result.isEmpty()?json.createObjectNode():json.readTree(result);
    }
    String account()throws Exception {
        String e=UUID.randomUUID()+"@example.test",p="Synthetic-only-"+UUID.randomUUID();
        call(post("/api/v2/auth/register"),null,Map.of("email",e,"password",p),202);
        call(post("/api/v2/auth/verify"),null,Map.of("token",delivered.get(e+":VERIFY")),204);
        return call(post("/api/v2/auth/mobile/login"),null,Map.of("email",e,"password",p),200).path("accessToken").asText();
    }
    @Test void scheduleReviewAndDiaryCrudAreScoped()throws Exception {
        String a=account(),b=account();var input=Map.of("title","Synthetic","date","2099-12-01");
        long id=call(post("/api/v2/schedules"),a,input,201).path("id").asLong();
        String owner=call(get("/api/v2/auth/me"),a,null,200).path("id").asText();
        call(get("/api/v2/schedules/"+id).header("X-Client-Id",owner),b,null,404);
        call(put("/api/v2/schedules/"+id),b,input,404);call(delete("/api/v2/schedules/"+id),b,null,404);
        call(put("/api/v2/schedules/"+id),a,input,200);
        var review=Map.of("mood","POSITIVE","quickMemo","Synthetic evidence.");
        call(put("/api/v2/schedules/"+id+"/review"),a,review,200);
        call(put("/api/v2/schedules/"+id+"/review"),b,review,404);
        call(get("/api/v2/schedules/"+id+"/review"),a,null,200);
        var diary=Map.of("title","Synthetic","content","Synthetic evidence.");
        call(put("/api/v2/diaries/2099-12-01"),a,diary,200);
        assertThat(call(get("/api/v2/diaries").param("q","Synthetic"),a,null,200).size()).isEqualTo(1);
        call(get("/api/v2/diaries/2099-12-01"),b,null,404);
        call(delete("/api/v2/diaries/2099-12-01"),b,null,404);
        call(delete("/api/v2/diaries/2099-12-01"),a,null,204);
        call(delete("/api/v2/schedules/"+id),a,null,204);
        call(get("/api/v2/schedules/"+id),a,null,404);
    }
    @Test void routineCrudCannotCrossAccounts()throws Exception {
        String a=account(),b=account();
        var input=Map.of("title","Synthetic class","daysMask",1,"startMinute",900,"endMinute",975,"startsOn","2099-12-01","endsOn","2099-12-08","zoneId","Asia/Seoul");
        long id=call(post("/api/v2/routines"),a,input,201).path("id").asLong();
        call(put("/api/v2/routines/"+id),a,input,200);
        call(put("/api/v2/routines/"+id),b,input,404);
        call(delete("/api/v2/routines/"+id),b,null,404);
        assertThat(call(get("/api/v2/routines"),b,null,200).isEmpty()).isTrue();
        call(delete("/api/v2/routines/"+id),a,null,204);
    }
    @Test void persistedAndDeviceAiUseFixtureAndPreserveOwnership()throws Exception {
        String a=account(),b=account();var ctx=Map.of("type","GENERAL","date","2099-12-01","zoneId","Asia/Seoul");
        long cid=call(post("/api/v2/ai/chat"),a,Map.of("context",ctx,"message","Synthetic evidence."),200).path("conversation").path("id").asLong();
        call(get("/api/v2/ai/conversations/"+cid),b,null,404);
        call(post("/api/v2/ai/chat"),b,Map.of("context",ctx,"conversationId",cid,"message","Synthetic"),404);
        call(post("/api/v2/ai/diary-draft"),b,Map.of("context",ctx,"conversationId",cid),404);
        assertThat(call(post("/api/v2/ai/diary-draft"),a,Map.of("context",ctx,"conversationId",cid),200).path("content").asText()).isEqualTo("Synthetic evidence.");
        var data=Map.of("date","2099-12-01","zoneId","Asia/Seoul","events",List.of(),"reviews",List.of(),"history",List.of(Map.of("role","user","content","Synthetic evidence.")),"message","Synthetic evidence.");
        call(post("/api/v2/ai/device/chat"),a,data,200);
        assertThat(call(post("/api/v2/ai/device/draft"),a,data,200).path("content").asText()).isEqualTo("Synthetic evidence.");
        assertThat(call(get("/api/v2/diaries"),a,null,200).isEmpty()).isTrue(); // generation is NOT persistence/approval
        call(post("/api/v2/ai/device/draft"),a,Map.of("date","2099-12-01","zoneId","Asia/Seoul","events",List.of(),"reviews",List.of(),"history",List.of()),400);
    }
    @Test void generatedProposalRequiresOwnerConfirmation()throws Exception {
        String a=account(),b=account();var ctx=Map.of("type","GENERAL","date","2099-12-01","zoneId","Asia/Seoul");
        var proposals=call(post("/api/v2/ai/chat"),a,Map.of("context",ctx,"message","2099-12-01 일정 추가해줘 시간 미정"),200).path("proposals");
        assertThat(proposals.size()).isEqualTo(1);long id=proposals.get(0).path("id").asLong();
        assertThat(call(get("/api/v2/schedules"),a,null,200).isEmpty()).isTrue();
        call(post("/api/v2/ai/proposals/"+id+"/confirm"),b,Map.of("confirmed",true),404);
        call(post("/api/v2/ai/proposals/"+id+"/confirm"),a,Map.of("confirmed",true),200);
        assertThat(call(get("/api/v2/schedules"),a,null,200).size()).isEqualTo(1);
        call(post("/api/v2/ai/proposals/"+id+"/confirm"),a,Map.of("confirmed",true),200);
        assertThat(call(get("/api/v2/schedules"),a,null,200).size()).isEqualTo(1);
    }
    @Test void launcherOriginRejectsExternalOrMalformedOrigins(){
        for(String value:List.of("http://localhost:5173","https://example.com","https://localhost/","https://localhost?x=1","https://user@localhost","https://localhost#fragment"))
            assertThatThrownBy(()->IsolatedDomainServer.validateOrigin(value)).isInstanceOf(IllegalArgumentException.class);
        IsolatedDomainServer.validateOrigin("https://localhost:5173");
    }
}