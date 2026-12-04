package com.lifediary.auth;

import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.net.*;
import java.net.http.*;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.*;
import javax.net.ssl.*;

/** Trust only the generated QA certificate; retain HTTPS hostname validation. */
public final class IsolatedDomainControl {
    private final ObjectMapper json=new ObjectMapper();
    private final HttpClient client;
    private final String base,key,instance,origin;
    private final int port;
    IsolatedDomainControl(Path directory)throws Exception{
        Properties properties=new Properties();try(var in=Files.newInputStream(directory.resolve("control.properties"))){properties.load(in);}
        var runtime=json.readTree(directory.resolve("runtime.json").toFile());port=runtime.get("port").asInt();
        origin=properties.getProperty("webOrigin","https://localhost:5173");base="https://localhost:"+port;key=properties.getProperty("controlKey");instance=properties.getProperty("instance");
        var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);
        try(var in=Files.newInputStream(directory.resolve("tls.cer"))){trust.setCertificateEntry("qa",CertificateFactory.getInstance("X.509").generateCertificate(in));}
        var manager=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());manager.init(trust);
        var ssl=SSLContext.getInstance("TLS");ssl.init(null,manager.getTrustManagers(),null);
        client=HttpClient.newBuilder().sslContext(ssl).connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
    }
    private JsonNode request(String method,String path,Object body,String access,boolean control,int expected)throws Exception{
        var builder=HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(10));
        if(control)builder.header("X-QA-Control",key);
        if(access!=null)builder.header("Authorization","Bearer "+access);
        builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if(body!=null)builder.header("Content-Type","application/json");
        var response=client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
        if(response.statusCode()!=expected)throw new IllegalStateException("QA status mismatch: "+expected+" / "+response.statusCode());
        return response.body().isEmpty()?json.createObjectNode():json.readTree(response.body());
    }
    private void status()throws Exception{
        if(!instance.equals(request("GET","/__qa/status",null,null,true,200).path("instance").asText()))throw new IllegalStateException("Different QA instance");
    }
    private String mail(String email,String purpose)throws Exception{
        return request("GET","/__qa/mail?email="+URLEncoder.encode(email,java.nio.charset.StandardCharsets.UTF_8)+"&purpose="+purpose,null,null,true,200).get("token").asText();
    }
    private void smoke()throws Exception{
        status();request("GET","/__qa/status",null,null,false,403);request("GET","/api/v2/schedules",null,null,false,401);
        String email=UUID.randomUUID()+"@example.test",password="QA-only-"+UUID.randomUUID(),next="QA-recovered-"+UUID.randomUUID();
        request("POST","/api/v2/auth/register",Map.of("email",email,"password",password),null,false,202);
        String original=mail(email,"VERIFY");
        request("POST","/api/v2/auth/verify-resend",Map.of("email",email),null,false,202);
        request("POST","/api/v2/auth/verify",Map.of("token",original),null,false,401);
        request("POST","/api/v2/auth/verify-recovery",Map.of("token",mail(email,"VERIFY_RECOVERY"),"password",next),null,false,204);
        var pair=request("POST","/api/v2/auth/mobile/login",Map.of("email",email,"password",next),null,false,200);
        request("GET","/api/v2/auth/me",null,pair.get("accessToken").asText(),false,200);
        var rotated=request("POST","/api/v2/auth/mobile/refresh",Map.of("token",pair.get("refreshToken").asText()),null,false,200);
        String access=rotated.get("accessToken").asText();
        request("POST","/api/v2/auth/logout",null,access,false,204);
        request("GET","/api/v2/auth/me",null,access,false,401);
        domainSmoke(); webSmoke(email,next); System.out.println("P2_SMOKE_PASS (verified TLS, auth, domain CRUD, IDOR, web CSRF/cookies; synthetic AI fixture only)");
    }
    private String account()throws Exception {
        String e=UUID.randomUUID()+"@example.test",p="Synthetic-only-"+UUID.randomUUID();
        request("POST","/api/v2/auth/register",Map.of("email",e,"password",p),null,false,202);
        request("POST","/api/v2/auth/verify",Map.of("token",mail(e,"VERIFY")),null,false,204);
        return request("POST","/api/v2/auth/mobile/login",Map.of("email",e,"password",p),null,false,200).path("accessToken").asText();
    }
    private void domainSmoke()throws Exception {
        String a=account(),b=account(),date="2099-12-01";
        var event=Map.of("title","Synthetic event","date",date);
        long id=request("POST","/api/v2/schedules",event,a,false,201).path("id").asLong();
        request("GET","/api/v2/schedules/"+id,null,a,false,200);
        request("PUT","/api/v2/schedules/"+id,event,a,false,200);
        for(String method:List.of("GET","PUT","DELETE")) request(method,"/api/v2/schedules/"+id,method.equals("PUT")?event:null,b,false,404);
        var review=Map.of("mood","POSITIVE","quickMemo","Synthetic evidence.");
        request("PUT","/api/v2/schedules/"+id+"/review",review,a,false,200);
        request("GET","/api/v2/schedules/"+id+"/review",null,b,false,404);
        request("PUT","/api/v2/schedules/"+id+"/review",review,b,false,404);
        var diary=Map.of("title","Synthetic","content","Synthetic evidence.","generatedByAi",false);
        request("PUT","/api/v2/diaries/"+date,diary,a,false,200);
        request("GET","/api/v2/diaries/"+date,null,a,false,200);
        request("GET","/api/v2/diaries/"+date,null,b,false,404);
        request("DELETE","/api/v2/diaries/"+date,null,b,false,404);
        if(request("GET","/api/v2/diaries?q=Synthetic",null,a,false,200).size()!=1)throw new IllegalStateException("Diary search failed");
        var routine=Map.of("title","Synthetic routine","daysMask",1,"startMinute",900,"endMinute",975,"startsOn",date,"endsOn","2099-12-08","zoneId","Asia/Seoul");
        long rid=request("POST","/api/v2/routines",routine,a,false,201).path("id").asLong();
        request("PUT","/api/v2/routines/"+rid,routine,a,false,200);
        request("PUT","/api/v2/routines/"+rid,routine,b,false,404);
        request("DELETE","/api/v2/routines/"+rid,null,b,false,404);
        var ctx=Map.of("type","GENERAL","date",date,"zoneId","Asia/Seoul");
        var chat=request("POST","/api/v2/ai/chat",Map.of("context",ctx,"message","Synthetic evidence."),a,false,200);
        long cid=chat.path("conversation").path("id").asLong();
        request("GET","/api/v2/ai/conversations/"+cid,null,b,false,404);
        request("POST","/api/v2/ai/chat",Map.of("context",ctx,"conversationId",cid,"message","Synthetic"),b,false,404);
        request("POST","/api/v2/ai/diary-draft",Map.of("context",ctx,"conversationId",cid),b,false,404);
        var draft=request("POST","/api/v2/ai/diary-draft",Map.of("context",ctx,"conversationId",cid),a,false,200);
        if(!draft.path("generatedByAi").asBoolean()||!draft.path("content").asText().contains("Synthetic evidence."))throw new IllegalStateException("Grounded fixture draft failed");
        var device=Map.of("date",date,"zoneId","Asia/Seoul","events",List.of(),"reviews",List.of(),"history",List.of(Map.of("role","user","content","Synthetic evidence.")),"message","Synthetic evidence.");
        request("POST","/api/v2/ai/device/chat",device,a,false,200);
        request("POST","/api/v2/ai/device/draft",device,a,false,200);
        var proposal=request("POST","/api/v2/ai/chat",Map.of("context",ctx,"message","2099-12-01 일정 추가해줘 시간 미정"),a,false,200).path("proposals");
        if(proposal.isEmpty())throw new IllegalStateException("Fixture proposal not produced");
        long pid=proposal.get(0).path("id").asLong();
        request("POST","/api/v2/ai/proposals/"+pid+"/confirm",Map.of("confirmed",true),b,false,404);
        request("POST","/api/v2/ai/proposals/"+pid+"/confirm",Map.of("confirmed",false),a,false,200);
        if(!request("GET","/api/v2/schedules",null,b,false,200).isEmpty() || !request("GET","/api/v2/routines",null,b,false,200).isEmpty())throw new IllegalStateException("Account lists leaked");
        request("DELETE","/api/v2/routines/"+rid,null,a,false,204);
        request("DELETE","/api/v2/diaries/"+date,null,a,false,204);
        request("DELETE","/api/v2/schedules/"+id,null,a,false,204);
    }
    private HttpResponse<String> web(String method,String path,Object body,String cookies,String csrf,String requestOrigin,int expected)throws Exception {
        var builder=HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(10));
        if(cookies!=null&&!cookies.isEmpty())builder.header("Cookie",cookies);
        if(csrf!=null)builder.header("X-XSRF-TOKEN",csrf);
        if(requestOrigin!=null)builder.header("Origin",requestOrigin);
        if(body!=null)builder.header("Content-Type","application/json");
        builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var response=client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
        if(response.statusCode()!=expected)throw new IllegalStateException("Web QA status mismatch: "+expected+" / "+response.statusCode());
        return response;
    }
    private String cookies(HttpResponse<String> response){return String.join("; ",response.headers().allValues("set-cookie").stream().map(x->x.split(";",2)[0]).toList());}
    private void webSmoke(String email,String password)throws Exception {
        var csrfResponse=web("GET","/api/v2/auth/web/csrf",null,null,null,origin,200);
        String csrf=json.readTree(csrfResponse.body()).path("token").asText(),csrfCookies=cookies(csrfResponse);
        var credentials=Map.of("email",email,"password",password);
        web("POST","/api/v2/auth/web/login",credentials,csrfCookies,null,origin,403);
        web("POST","/api/v2/auth/web/login",credentials,csrfCookies,csrf,"https://evil.test",403);
        var login=web("POST","/api/v2/auth/web/login",credentials,csrfCookies,csrf,origin,204);
        if(login.headers().allValues("set-cookie").stream().anyMatch(x->!x.contains("Secure")||!x.contains("HttpOnly")||!x.contains("SameSite=Lax")))throw new IllegalStateException("Cookie flags missing");
        String auth=cookies(login),all=auth+"; "+csrfCookies;
        web("GET","/api/v2/auth/me",null,all,null,origin,200);
        web("POST","/api/v2/schedules",Map.of("title","Synthetic web","date","2099-12-02"),all,null,origin,403);
        web("POST","/api/v2/schedules",Map.of("title","Synthetic web","date","2099-12-02"),all,csrf,origin,201);
        var refreshed=web("POST","/api/v2/auth/web/refresh",null,all,csrf,origin,204);
        all=cookies(refreshed)+"; "+csrfCookies;
        web("POST","/api/v2/auth/logout",null,all,csrf,origin,204);
        web("GET","/api/v2/auth/me",null,all,null,origin,401);
    }
    private void stop()throws Exception{
        status();request("POST","/__qa/stop",null,null,true,202);
        for(int i=0;i<100;i++){
            Thread.sleep(100);
            try(var socket=new Socket()){socket.connect(new InetSocketAddress("127.0.0.1",port),100);}
            catch(java.io.IOException closed){System.out.println("QA_STOPPED (port closed)");return;}
        }
        throw new IllegalStateException("QA server did not stop");
    }
    public static void main(String[] args)throws Exception{
        if(args.length<2)throw new IllegalArgumentException("runDirectory action [syntheticEmail purpose]");
        var control=new IsolatedDomainControl(Path.of(args[0]));
        switch(args[1]){
            case "status"->{control.status();System.out.println("QA_RUNNING "+control.base);}
            case "smoke"->control.smoke();
            case "stop"->control.stop();
            case "mail"->{control.status();if(args.length!=4||!args[2].endsWith("@example.test"))throw new IllegalArgumentException("Synthetic mail only");System.out.println(control.mail(args[2],args[3]));}
            default->throw new IllegalArgumentException("Unknown QA action");
        }
    }
}
