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
public final class IsolatedAuthControl {
    private final ObjectMapper json=new ObjectMapper();
    private final HttpClient client;
    private final String base,key,instance;
    private final int port;
    IsolatedAuthControl(Path directory)throws Exception{
        Properties properties=new Properties();try(var in=Files.newInputStream(directory.resolve("control.properties"))){properties.load(in);}
        var runtime=json.readTree(directory.resolve("runtime.json").toFile());port=runtime.get("port").asInt();
        base="https://localhost:"+port;key=properties.getProperty("controlKey");instance=properties.getProperty("instance");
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
        status();request("GET","/__qa/status",null,null,false,403);request("GET","/api/v2/schedules",null,null,false,404);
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
        System.out.println("QA_SMOKE_PASS (TLS, recovery, login, refresh, logout, isolation)");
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
        var control=new IsolatedAuthControl(Path.of(args[0]));
        switch(args[1]){
            case "status"->{control.status();System.out.println("QA_RUNNING "+control.base);}
            case "smoke"->control.smoke();
            case "stop"->control.stop();
            case "mail"->{control.status();if(args.length!=4||!args[2].endsWith("@example.test"))throw new IllegalArgumentException("Synthetic mail only");System.out.println(control.mail(args[2],args[3]));}
            default->throw new IllegalArgumentException("Unknown QA action");
        }
    }
}
