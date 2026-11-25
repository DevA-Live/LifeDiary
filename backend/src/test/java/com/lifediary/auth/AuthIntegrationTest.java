package com.lifediary.auth;

import com.fasterxml.jackson.databind.*;
import com.lifediary.AiGateway;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:w1;MODE=MySQL;DB_CLOSE_DELAY=-1","spring.datasource.username=sa","spring.datasource.password=","spring.jpa.hibernate.ddl-auto=create-drop"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class AuthIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper json; @Autowired JdbcTemplate jdbc;
    @Autowired AuthService service; @Autowired AccountRepository accounts; @Autowired TokenRepository tokens;
    @Autowired SessionRepository sessions; @Autowired OneTimeRepository oneTimes; @Autowired AuditRepository audits;
    @Autowired AuthThrottle throttle;
    @Autowired com.lifediary.ConversationRepository conversations; @Autowired com.lifediary.ProposalRepository proposals;
    @MockBean AuthMail mail; @MockBean AiGateway ai;
    final Map<String,String> delivered=new ConcurrentHashMap<>();
    static final String PASSWORD="Synthetic-Only!Password-2026";
    static final String NEXT="Changed-Synthetic!Password-2026";
    @BeforeEach void prepare(){
        jdbc.update("delete from auth_rate");delivered.clear();
        doAnswer(inv->{delivered.put(inv.getArgument(0)+":"+inv.getArgument(1),inv.getArgument(2));return null;}).when(mail).deliver(anyString(),anyString(),anyString());
    }
    String email(){return UUID.randomUUID()+"@example.test";}
    MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder r,Object data)throws Exception{return r.secure(true).contentType("application/json").content(json.writeValueAsString(data));}
    JsonNode response(ResultActions result)throws Exception{return json.readTree(result.andReturn().getResponse().getContentAsString());}
    String registered()throws Exception{
        String e=email();mvc.perform(body(post("/api/v2/auth/register"),Map.of("email",e,"password",PASSWORD))).andExpect(status().isAccepted());
        mvc.perform(body(post("/api/v2/auth/verify"),Map.of("token",delivered.get(e+":VERIFY")))).andExpect(status().isNoContent());return e;
    }
    JsonNode login(String e)throws Exception{return response(mvc.perform(body(post("/api/v2/auth/mobile/login"),Map.of("email",e,"password",PASSWORD))).andExpect(status().isOk()));}
    String access()throws Exception{return login(registered()).get("accessToken").asText();}
    MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder r,String token){return r.secure(true).header("Authorization","Bearer "+token);}
    Map<String,Object> event(){return Map.of("title","Synthetic event","date","2026-11-24");}

    @Test void signupVerificationHashAndNoCredentialLogging(CapturedOutput logs)throws Exception{
        String e=email();var input=Map.of("email",e,"password",PASSWORD,"role","ADMIN");
        mvc.perform(body(post("/api/v2/auth/register"),input)).andExpect(status().isAccepted()).andExpect(content().string(""));
        mvc.perform(body(post("/api/v2/auth/mobile/login"),input)).andExpect(status().isUnauthorized());
        String verify=delivered.get(e+":VERIFY");
        mvc.perform(body(post("/api/v2/auth/verify"),Map.of("token",verify))).andExpect(status().isNoContent());
        mvc.perform(body(post("/api/v2/auth/verify"),Map.of("token",verify))).andExpect(status().isUnauthorized());
        JsonNode pair=login(e);String at=pair.get("accessToken").asText();
        assertThat(accounts.findByEmail(e).orElseThrow().passwordHash).startsWith("$argon2id$").doesNotContain(PASSWORD);
        assertThat(tokens.findById(at)).isEmpty();assertThat(tokens.findById(TokenSecrets.hash(at))).isPresent();
        mvc.perform(auth(get("/api/v2/auth/me"),at)).andExpect(status().isOk()).andExpect(jsonPath("passwordHash").doesNotExist()).andExpect(jsonPath("id").exists());
        mvc.perform(auth(get("/admin"),at)).andExpect(status().isForbidden());
        mvc.perform(body(post("/api/v2/auth/mobile/login"),Map.of("email",e,"password","Wrong-Synthetic-Password"))).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/mobile/login"),Map.of("email","invalid","password",PASSWORD))).andExpect(status().isBadRequest());
        assertThat(logs.getAll()).doesNotContain(PASSWORD,verify,at,pair.get("refreshToken").asText(),"Wrong-Synthetic-Password");
        assertThat(audits.findAll()).anyMatch(a->a.event.equals("LOGIN")&&a.outcome.equals("DENIED"));
    }
    @Test void tokensRotateAndReplayRevokesFamily()throws Exception{
        var pair=login(registered());String old=pair.get("refreshToken").asText();
        var next=response(mvc.perform(body(post("/api/v2/auth/mobile/refresh"),Map.of("token",old))).andExpect(status().isOk()));
        assertThat(next.get("refreshToken").asText()).isNotEqualTo(old);
        mvc.perform(auth(get("/api/v2/auth/me"),next.get("accessToken").asText())).andExpect(status().isOk());
        mvc.perform(body(post("/api/v2/auth/mobile/refresh"),Map.of("token",old))).andExpect(status().isUnauthorized());
        mvc.perform(auth(get("/api/v2/auth/me"),next.get("accessToken").asText())).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/mobile/refresh"),Map.of("token",next.get("refreshToken").asText()))).andExpect(status().isUnauthorized());
    }
    @Test void concurrentRefreshHasOneWinnerAndRevokesReplayedFamily()throws Exception{
        var pair=login(registered());String rt=pair.get("refreshToken").asText();var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            Callable<Object> attempt=()->{gate.await();try{return service.refresh(rt,"MOBILE");}catch(AuthFailure e){return e.status;}};
            var a=pool.submit(attempt);var b=pool.submit(attempt);gate.countDown();var results=List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));
            assertThat(results.stream().filter(x->x instanceof AuthService.Tokens).count()).isEqualTo(1);
            assertThat(results).contains(401);
            assertThatThrownBy(()->service.authenticate(pair.get("accessToken").asText(),"MOBILE")).isInstanceOf(AuthFailure.class);
        }
    }
    @Test void logoutAndSessionOwnership()throws Exception{
        String e=registered();var first=login(e);String at=first.get("accessToken").asText();var second=login(e);
        String sid=response(mvc.perform(auth(get("/api/v2/auth/sessions"),at))).get(0).get("id").asText();
        mvc.perform(auth(delete("/api/v2/auth/sessions/"+sid),access())).andExpect(status().isNotFound());
        mvc.perform(auth(post("/api/v2/auth/logout"),at)).andExpect(status().isNoContent());
        mvc.perform(auth(get("/api/v2/auth/me"),at)).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/mobile/refresh"),Map.of("token",first.get("refreshToken").asText()))).andExpect(status().isUnauthorized());
        mvc.perform(auth(get("/api/v2/auth/me"),second.get("accessToken").asText())).andExpect(status().isOk());
        mvc.perform(auth(post("/api/v2/auth/logout-all"),second.get("accessToken").asText())).andExpect(status().isNoContent());
        mvc.perform(auth(get("/api/v2/auth/me"),second.get("accessToken").asText())).andExpect(status().isUnauthorized());
    }
    @Test void accountIsolationRejectsForgedClientIdsAndIdor()throws Exception{
        String a=access(),b=access();String owner=response(mvc.perform(auth(get("/api/v2/auth/me"),a))).get("id").asText();
        var created=response(mvc.perform(body(auth(post("/api/v2/schedules"),a),event())).andExpect(status().isCreated()));long id=created.get("id").asLong();
        mvc.perform(auth(get("/api/v2/schedules/"+id),b).header("X-Client-Id",owner)).andExpect(status().isNotFound());
        mvc.perform(body(auth(put("/api/v2/schedules/"+id),b),event())).andExpect(status().isNotFound());
        mvc.perform(auth(delete("/api/v2/schedules/"+id),b)).andExpect(status().isNotFound());
        mvc.perform(auth(get("/api/v2/schedules/"+id+"/review"),b)).andExpect(status().isNotFound());
        mvc.perform(body(auth(put("/api/v2/schedules/"+id+"/review"),b),Map.of("mood","POSITIVE","quickMemo","Synthetic"))).andExpect(status().isNotFound());
        mvc.perform(auth(get("/api/v2/schedules"),b).header("X-Client-Id",owner).param("userId",owner)).andExpect(content().json("[]"));
        mvc.perform(body(auth(put("/api/v2/diaries/2026-11-24"),a),Map.of("title","Synthetic diary","content","Only test data"))).andExpect(status().isOk());
        mvc.perform(auth(get("/api/v2/diaries/2026-11-24"),b)).andExpect(status().isNotFound());
        mvc.perform(auth(delete("/api/v2/diaries/2026-11-24"),b)).andExpect(status().isNotFound());
        mvc.perform(auth(get("/api/v2/diaries"),b)).andExpect(content().json("[]"));
        mvc.perform(auth(get("/api/v2/schedules/"+id),a)).andExpect(status().isOk());
    }
    @Test void unauthenticatedLegacyAndInsecureRequestsDenied()throws Exception{
        for(String path:List.of("/api/v2/schedules","/api/v2/diaries","/api/v2/routines","/api/ai/conversations","/api/schedules"))
            mvc.perform(get(path).secure(true).header("X-Client-Id",UUID.randomUUID())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/ai/device/chat").secure(true)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/auth/me")).andExpect(status().isBadRequest());
        mvc.perform(auth(get("/api/schedules"),access())).andExpect(status().isForbidden());
        mvc.perform(auth(get("/api/v2/auth/me"),"invalid-token")).andExpect(status().isUnauthorized());
        verifyNoInteractions(ai);
    }
    @Test void expiryAndDisabledAccountsRejected()throws Exception{
        String e=registered();var pair=login(e);String at=pair.get("accessToken").asText();
        var t=tokens.findById(TokenSecrets.hash(at)).orElseThrow();t.expiresAt=Instant.EPOCH;tokens.saveAndFlush(t);
        mvc.perform(auth(get("/api/v2/auth/me"),at)).andExpect(status().isUnauthorized());
        var rt=tokens.findById(TokenSecrets.hash(pair.get("refreshToken").asText())).orElseThrow();rt.expiresAt=Instant.EPOCH;tokens.saveAndFlush(rt);
        mvc.perform(body(post("/api/v2/auth/mobile/refresh"),Map.of("token",pair.get("refreshToken").asText()))).andExpect(status().isUnauthorized());
        pair=login(e);var account=accounts.findByEmail(e).orElseThrow();account.enabled=false;accounts.saveAndFlush(account);
        mvc.perform(auth(get("/api/v2/auth/me"),pair.get("accessToken").asText())).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/mobile/login"),Map.of("email",e,"password",PASSWORD))).andExpect(status().isUnauthorized());
    }
    @Test void passwordChangeRevokesAllSessions()throws Exception{
        String e=registered();var first=login(e);var second=login(e);String at=first.get("accessToken").asText();
        mvc.perform(body(auth(post("/api/v2/auth/password"),at),Map.of("currentPassword","Incorrect-password","newPassword",NEXT))).andExpect(status().isUnauthorized());
        mvc.perform(body(auth(post("/api/v2/auth/password"),at),Map.of("currentPassword",PASSWORD,"newPassword",NEXT))).andExpect(status().isNoContent());
        mvc.perform(auth(get("/api/v2/auth/me"),second.get("accessToken").asText())).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/mobile/login"),Map.of("email",e,"password",PASSWORD))).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/mobile/login"),Map.of("email",e,"password",NEXT))).andExpect(status().isOk());
    }
    @Test void resetIsSingleUseExpiresAndRevokesSessions()throws Exception{
        String e=registered();var pair=login(e);
        mvc.perform(body(post("/api/v2/auth/reset-request"),Map.of("email",email()))).andExpect(status().isAccepted()).andExpect(content().string(""));
        mvc.perform(body(post("/api/v2/auth/reset-request"),Map.of("email",e))).andExpect(status().isAccepted()).andExpect(content().string(""));
        String raw=delivered.get(e+":RESET");var t=oneTimes.findById(TokenSecrets.hash(raw)).orElseThrow();t.expiresAt=Instant.EPOCH;oneTimes.saveAndFlush(t);
        mvc.perform(body(post("/api/v2/auth/reset"),Map.of("token",raw,"password",NEXT))).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/reset-request"),Map.of("email",e))).andExpect(status().isAccepted());raw=delivered.get(e+":RESET");
        mvc.perform(body(post("/api/v2/auth/reset"),Map.of("token",raw,"password",NEXT))).andExpect(status().isNoContent());
        mvc.perform(body(post("/api/v2/auth/reset"),Map.of("token",raw,"password",PASSWORD))).andExpect(status().isUnauthorized());
        mvc.perform(auth(get("/api/v2/auth/me"),pair.get("accessToken").asText())).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/mobile/login"),Map.of("email",e,"password",NEXT))).andExpect(status().isOk());
    }
    @Test void loginRateLimitPersistsAndDoesNotRevealAccount()throws Exception{
        String e=email();for(int i=0;i<10;i++)mvc.perform(body(post("/api/v2/auth/mobile/login"),Map.of("email",e,"password",PASSWORD))).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/mobile/login"),Map.of("email",e,"password",PASSWORD))).andExpect(status().isTooManyRequests());
        assertThat(jdbc.queryForObject("select count(*) from auth_rate",Integer.class)).isGreaterThan(0);
        assertThat(audits.findAll()).anyMatch(a->a.event.equals("RATE_LIMIT"));
    }
    @Test void webCookiesCsrfOriginAndChannelSeparation()throws Exception{
        String e=registered();var input=Map.of("email",e,"password",PASSWORD);
        mvc.perform(body(post("/api/v2/auth/web/login"),input).header("Origin","https://lifediary.test")).andExpect(status().isForbidden());
        mvc.perform(body(post("/api/v2/auth/web/login").with(csrf()),input).header("Origin","https://evil.test")).andExpect(status().isForbidden());
        var res=mvc.perform(body(post("/api/v2/auth/web/login").with(csrf()),input).header("Origin","https://lifediary.test")).andExpect(status().isNoContent()).andReturn().getResponse();
        var ac=res.getCookie(AuthSecurity.ACCESS);var rc=res.getCookie(AuthSecurity.REFRESH);
        assertThat(ac).isNotNull();assertThat(ac.isHttpOnly()).isTrue();assertThat(ac.getSecure()).isTrue();assertThat(ac.getPath()).isEqualTo("/");assertThat(ac.getDomain()).isNull();
        assertThat(res.getHeaders("Set-Cookie")).allMatch(x->x.contains("SameSite=Lax")&&x.contains("Secure")&&x.contains("HttpOnly"));
        mvc.perform(get("/api/v2/auth/me").secure(true).cookie(ac)).andExpect(status().isOk());
        mvc.perform(auth(get("/api/v2/auth/me"),ac.getValue())).andExpect(status().isUnauthorized());
        mvc.perform(auth(get("/api/v2/auth/me"),access()).cookie(ac)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v2/auth/web/refresh").secure(true).cookie(rc).header("Origin","https://lifediary.test")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/auth/web/refresh").secure(true).cookie(rc).header("Origin","https://lifediary.test").with(csrf())).andExpect(status().isNoContent());
        mvc.perform(post("/api/v2/auth/logout").secure(true).cookie(ac).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/auth/logout").secure(true).cookie(ac).header("Origin","https://lifediary.test").with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/v2/auth/me").secure(true).cookie(ac)).andExpect(status().isUnauthorized());
    }
    @Test void realCsrfCookieRoundTrip()throws Exception{
        String e=registered();var bootstrap=mvc.perform(get("/api/v2/auth/web/csrf").secure(true)).andExpect(status().isOk()).andReturn().getResponse();
        var csrfCookie=bootstrap.getCookie("__Host-ld_csrf");String csrfToken=json.readTree(bootstrap.getContentAsString()).get("token").asText();
        assertThat(csrfCookie).isNotNull();assertThat(csrfCookie.getSecure()).isTrue();
        mvc.perform(body(post("/api/v2/auth/web/login"),Map.of("email",e,"password",PASSWORD)).header("Origin","https://lifediary.test").cookie(csrfCookie).header("X-XSRF-TOKEN",csrfToken)).andExpect(status().isNoContent());
    }
    @Test void databaseBoundaryRejectsPersistentAndRemoteDatabases(){
        for(String url:List.of("jdbc:mysql://127.0.0.1:3306/lifediary","jdbc:h2:file:./private","jdbc:h2:tcp://localhost/x","jdbc:h2:mem:test;INIT=RUNSCRIPT FROM 'x'"))
            assertThatThrownBy(()->IsolatedDatabaseBoundary.validate(url)).isInstanceOf(IllegalStateException.class);
        IsolatedDatabaseBoundary.validate("jdbc:h2:mem:test;MODE=MySQL;DB_CLOSE_DELAY=-1");
    }
    @Test void routineAndAiParentOwnershipEnforced()throws Exception{
        String a=access(),b=access();UUID owner=UUID.fromString(response(mvc.perform(auth(get("/api/v2/auth/me"),a))).get("id").asText());
        var routine=Map.of("title","Synthetic class","daysMask",1,"startMinute",900,"endMinute",975,"startsOn","2026-11-24","endsOn","2026-12-01","zoneId","Asia/Seoul");
        var saved=response(mvc.perform(body(auth(post("/api/v2/routines"),a),routine)).andExpect(status().isCreated()));long id=saved.get("id").asLong();
        mvc.perform(auth(get("/api/v2/routines"),b)).andExpect(content().json("[]"));
        mvc.perform(body(auth(put("/api/v2/routines/"+id),b),routine)).andExpect(status().isNotFound());
        mvc.perform(auth(delete("/api/v2/routines/"+id),b)).andExpect(status().isNotFound());
        var c=new com.lifediary.Conversation();c.clientId=owner;c.contextType=com.lifediary.Conversation.ContextType.GENERAL;c.date=java.time.LocalDate.of(2026,11,24);c.zoneId="Asia/Seoul";conversations.saveAndFlush(c);
        var p=new com.lifediary.AiProposal();p.clientId=owner;p.conversationId=c.id;p.action="CREATE";proposals.saveAndFlush(p);
        mvc.perform(auth(get("/api/v2/ai/conversations/"+c.id),b)).andExpect(status().isNotFound());
        mvc.perform(auth(get("/api/v2/ai/conversations"),b)).andExpect(content().json("[]"));
        mvc.perform(body(auth(post("/api/v2/ai/proposals/"+p.id+"/confirm"),b),Map.of("confirmed",true))).andExpect(status().isNotFound());
        var context=Map.of("type","GENERAL","date","2026-11-24","zoneId","Asia/Seoul");
        mvc.perform(body(auth(post("/api/v2/ai/chat"),b),Map.of("conversationId",c.id,"context",context,"message","Synthetic message"))).andExpect(status().isNotFound());
        mvc.perform(body(auth(post("/api/v2/ai/diary-draft"),b),Map.of("conversationId",c.id,"context",context))).andExpect(status().isNotFound());
        verifyNoInteractions(ai);
    }
    @Test void concurrentResetOnlyOneConsumption()throws Exception{
        String e=registered();service.requestReset(e);String raw=delivered.get(e+":RESET");var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            Callable<Integer> attempt=()->{gate.await();try{service.reset(raw,NEXT);return 204;}catch(AuthFailure failure){return failure.status;}};
            var a=pool.submit(attempt);var b=pool.submit(attempt);gate.countDown();assertThat(List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(204,401);
        }
    }
    @Test void ownSessionRevocationAndAbsoluteExpiry()throws Exception{
        String e=registered();var pair=login(e);String at=pair.get("accessToken").asText();var identity=service.authenticate(at,"MOBILE");
        mvc.perform(auth(delete("/api/v2/auth/sessions/"+identity.sessionId()),at)).andExpect(status().isNoContent());
        mvc.perform(auth(get("/api/v2/auth/me"),at)).andExpect(status().isUnauthorized());
        pair=login(e);at=pair.get("accessToken").asText();identity=service.authenticate(at,"MOBILE");var s=sessions.findById(identity.sessionId()).orElseThrow();s.expiresAt=Instant.EPOCH;sessions.saveAndFlush(s);
        mvc.perform(auth(get("/api/v2/auth/me"),at)).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/mobile/refresh"),Map.of("token",pair.get("refreshToken").asText()))).andExpect(status().isUnauthorized());
    }
    @Test void missingMailAdapterFailsClosedAndRollsBackRegistration()throws Exception{
        String e=email();doThrow(new AuthFailure(503,"MAIL_NOT_CONFIGURED")).when(mail).deliver(eq(e),anyString(),anyString());
        mvc.perform(body(post("/api/v2/auth/register"),Map.of("email",e,"password",PASSWORD))).andExpect(status().isServiceUnavailable());
        assertThat(accounts.findByEmail(e)).isEmpty();
    }
    @Test void concurrentDuplicateRegistrationDoesNotOverwritePassword()throws Exception{
        String e=email();var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            Callable<Integer> attempt=()->{gate.await();return mvc.perform(body(post("/api/v2/auth/register"),Map.of("email",e,"password",PASSWORD))).andReturn().getResponse().getStatus();};
            var a=pool.submit(attempt);var b=pool.submit(attempt);gate.countDown();assertThat(List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))).containsOnly(202);
        }
        String hash=accounts.findByEmail(e).orElseThrow().passwordHash;
        mvc.perform(body(post("/api/v2/auth/register"),Map.of("email",e,"password",NEXT))).andExpect(status().isAccepted());
        assertThat(accounts.findByEmail(e).orElseThrow().passwordHash).isEqualTo(hash);
        verify(mail,times(1)).deliver(eq(e),eq("VERIFY"),anyString());
    }
    @Test void w11ExpiredVerificationRecoveryRequiresMailboxAndNewPassword()throws Exception{
        String e=email();service.register(e,PASSWORD);
        String old=delivered.get(e+":VERIFY");var expired=oneTimes.findById(TokenSecrets.hash(old)).orElseThrow();expired.expiresAt=Instant.EPOCH;oneTimes.saveAndFlush(expired);
        mvc.perform(body(post("/api/v2/auth/verify"),Map.of("token",old))).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/register"),Map.of("email",e,"password",NEXT))).andExpect(status().isAccepted());
        mvc.perform(body(post("/api/v2/auth/verify-resend"),Map.of("email",e))).andExpect(status().isAccepted());
        String recovery=delivered.get(e+":VERIFY_RECOVERY");
        mvc.perform(body(post("/api/v2/auth/verify"),Map.of("token",recovery))).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/verify-recovery"),Map.of("token",recovery,"password",NEXT))).andExpect(status().isNoContent());
        mvc.perform(body(post("/api/v2/auth/verify-recovery"),Map.of("token",recovery,"password",PASSWORD))).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/mobile/login"),Map.of("email",e,"password",PASSWORD))).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/mobile/login"),Map.of("email",e,"password",NEXT))).andExpect(status().isOk());
    }
    @Test void w11ResendInvalidatesAllEarlierVerificationTokens()throws Exception{
        String e=email();service.register(e,PASSWORD);String first=delivered.get(e+":VERIFY");
        service.resendVerification(e);String second=delivered.get(e+":VERIFY_RECOVERY");
        service.resendVerification(e);String third=delivered.get(e+":VERIFY_RECOVERY");
        assertThat(third).isNotEqualTo(second);
        mvc.perform(body(post("/api/v2/auth/verify"),Map.of("token",first))).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/verify-recovery"),Map.of("token",second,"password",NEXT))).andExpect(status().isUnauthorized());
        var token=oneTimes.findById(TokenSecrets.hash(third)).orElseThrow();token.expiresAt=Instant.EPOCH;oneTimes.saveAndFlush(token);
        mvc.perform(body(post("/api/v2/auth/verify-recovery"),Map.of("token",third,"password",NEXT))).andExpect(status().isUnauthorized());
        service.resendVerification(e);service.recoverVerification(delivered.get(e+":VERIFY_RECOVERY"),NEXT);
        assertThat(accounts.findByEmail(e).orElseThrow().verified).isTrue();
    }
    @Test void w11ResendIsGenericForMissingVerifiedAndDisabledAccounts()throws Exception{
        String verified=registered(),disabled=email();service.register(disabled,PASSWORD);var a=accounts.findByEmail(disabled).orElseThrow();a.enabled=false;accounts.saveAndFlush(a);
        clearInvocations(mail);
        for(String e:List.of(email(),verified,disabled))mvc.perform(body(post("/api/v2/auth/verify-resend"),Map.of("email",e))).andExpect(status().isAccepted()).andExpect(content().string(""));
        verifyNoInteractions(mail);
    }
    @Test void w11ResendCooldownAndFifteenMinuteQuota()throws Exception{
        String e=email();service.register(e,PASSWORD);
        mvc.perform(body(post("/api/v2/auth/verify-resend"),Map.of("email",e))).andExpect(status().isAccepted());
        mvc.perform(body(post("/api/v2/auth/verify-resend"),Map.of("email",e))).andExpect(status().isTooManyRequests());
        // All attempts count toward the 15-minute budget, including cooldown rejections.
        for(int i=0;i<3;i++){
            jdbc.update("update auth_rate set window_start=window_start-61");
            mvc.perform(body(post("/api/v2/auth/verify-resend"),Map.of("email",e))).andExpect(status().isAccepted());
        }
        jdbc.update("update auth_rate set window_start=window_start-61");
        mvc.perform(body(post("/api/v2/auth/verify-resend"),Map.of("email",e))).andExpect(status().isTooManyRequests());
        verify(mail,times(4)).deliver(eq(e),eq("VERIFY_RECOVERY"),anyString());
    }
    @Test void w11FailedResendRollsBackInvalidation()throws Exception{
        String e=email();service.register(e,PASSWORD);String old=delivered.get(e+":VERIFY");
        doThrow(new AuthFailure(503,"MAIL_NOT_CONFIGURED")).when(mail).deliver(eq(e),eq("VERIFY_RECOVERY"),anyString());
        mvc.perform(body(post("/api/v2/auth/verify-resend"),Map.of("email",e))).andExpect(status().isServiceUnavailable());
        mvc.perform(body(post("/api/v2/auth/verify"),Map.of("token",old))).andExpect(status().isNoContent());
        assertThat(oneTimes.findByUserId(accounts.findByEmail(e).orElseThrow().id)).noneMatch(t->t.kind.equals("VERIFY_RECOVERY"));
    }
    @Test void w11ConcurrentRecoveryHasOneWinner()throws Exception{
        String e=email();service.register(e,PASSWORD);service.resendVerification(e);String raw=delivered.get(e+":VERIFY_RECOVERY");var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            Callable<Integer> action=()->{gate.await();try{service.recoverVerification(raw,NEXT);return 204;}catch(AuthFailure failure){return failure.status;}};
            var a=pool.submit(action);var b=pool.submit(action);gate.countDown();assertThat(List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(204,401);
        }
    }
    @Test void w11ConcurrentResendsCannotBypassCooldown()throws Exception{
        String e=email();service.register(e,PASSWORD);var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            Callable<Integer> action=()->{gate.await();return mvc.perform(body(post("/api/v2/auth/verify-resend"),Map.of("email",e))).andReturn().getResponse().getStatus();};
            var a=pool.submit(action);var b=pool.submit(action);gate.countDown();assertThat(List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(202,429);
        }
        verify(mail,times(1)).deliver(eq(e),eq("VERIFY_RECOVERY"),anyString());
    }
    @Test void w11RecoveryValidationAndSensitiveLogging(CapturedOutput logs)throws Exception{
        String e=email();service.register(e,PASSWORD);service.resendVerification(e);String raw=delivered.get(e+":VERIFY_RECOVERY");
        mvc.perform(body(post("/api/v2/auth/verify-recovery"),Map.of("token",raw,"password","short"))).andExpect(status().isBadRequest());
        mvc.perform(body(post("/api/v2/auth/reset"),Map.of("token",raw,"password",NEXT))).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/v2/auth/verify-resend"),Map.of("email",e)).header("Origin","https://evil.test")).andExpect(status().isForbidden());
        mvc.perform(body(post("/api/v2/auth/verify-recovery"),Map.of("token",raw,"password",NEXT))).andExpect(status().isNoContent());
        assertThat(logs.getAll()).doesNotContain(raw,PASSWORD,NEXT);
    }
    @Test void concurrentRateLimitCannotExceedAllowance()throws Exception{
        var gate=new CountDownLatch(1);List<Future<Integer>> pending=new ArrayList<>();String identity=UUID.randomUUID().toString();
        try(var pool=Executors.newFixedThreadPool(6)){
            for(int i=0;i<6;i++)pending.add(pool.submit(()->{gate.await();try{throttle.check("TEST",identity,3,900);return 200;}catch(AuthFailure failure){return failure.status;}}));
            gate.countDown();List<Integer> result=new ArrayList<>();for(var future:pending)result.add(future.get(15,TimeUnit.SECONDS));
            assertThat(result.stream().filter(s->s==200).count()).isEqualTo(3);assertThat(result.stream().filter(s->s==429).count()).isEqualTo(3);
        }
    }
}
