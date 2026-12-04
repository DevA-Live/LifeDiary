package com.lifediary.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifediary.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.*;
import org.springframework.core.Ordered;

/** Test classpath only. Never packaged in the production JAR. Synthetic mail and deterministic AI fixture only. */
public final class IsolatedDomainServer {
    static final Map<String,String> MAIL=new ConcurrentHashMap<>();
    static Properties settings;
    static Path directory;

    public static void main(String[] args)throws Exception{
        if(args.length!=1)throw new IllegalArgumentException("Pass isolated run directory only");
        directory=Path.of(args[0]).toAbsolutePath();settings=new Properties();
        try(var input=Files.newInputStream(directory.resolve("control.properties"))){settings.load(input);}
        validateOrigin(settings.getProperty("webOrigin","https://localhost:5173"));
        var app=new SpringApplication(LifeDiaryApplication.class,TestSetup.class);
        String database="jdbc:h2:mem:p2_"+UUID.randomUUID().toString().replace("-","")+";MODE=MySQL";
        var context=(ServletWebServerApplicationContext)app.run(
            "--spring.config.location=optional:classpath:/application.properties",
            "--spring.datasource.url="+database,
            "--spring.datasource.hikari.jdbc-url="+database, "--spring.datasource.username=sa", "--spring.datasource.password=",
            "--spring.jpa.hibernate.ddl-auto=create-drop", "--spring.h2.console.enabled=false",
            "--server.address=127.0.0.1", "--server.port="+settings.getProperty("port","0"),
            "--server.ssl.enabled=true", "--server.ssl.key-store="+directory.resolve("tls.p12").toUri(),
            "--server.ssl.key-store-type=PKCS12", "--server.ssl.key-store-password="+settings.getProperty("storePassword"),
            "--lifediary.auth.rate-secret="+settings.getProperty("controlKey"),
            "--lifediary.auth.web-origin="+settings.getProperty("webOrigin","https://localhost:5173"), "--server.forward-headers-strategy=none",
            "--server.tomcat.accesslog.enabled=false", "--spring.main.log-startup-info=false");
        new ObjectMapper().writeValue(directory.resolve("runtime.json").toFile(),Map.of(
            "port",context.getWebServer().getPort(),"pid",ProcessHandle.current().pid(),"instance",settings.getProperty("instance")));
    }

    static void validateOrigin(String value) {
        var uri=java.net.URI.create(value);
        if(!"https".equals(uri.getScheme()) || !Set.of("localhost","127.0.0.1").contains(uri.getHost()) || uri.getRawUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null || (uri.getRawPath()!=null&&!uri.getRawPath().isEmpty()))
            throw new IllegalArgumentException("Exact loopback HTTPS web origin required");
    }

    @TestConfiguration(proxyBeanMethods=false)
    static class TestSetup {
        @Bean @Primary AuthMail syntheticMail(){return (email,kind,token)->{
            if(!email.endsWith("@example.test"))throw new AuthFailure(400,"SYNTHETIC_EMAIL_REQUIRED");
            MAIL.put(email+":"+kind,token);
        };}
        @Bean @Primary AiGateway syntheticAi(){return new SyntheticDomainAi();}
        @Bean FilterRegistrationBean<Filter> isolatedBoundary(ConfigurableApplicationContext context){
            Filter filter=(request,response,chain)->{
                var r=(HttpServletRequest)request;var s=(HttpServletResponse)response;
                s.setHeader("Cache-Control","no-store");
                String path=r.getRequestURI();
                if(path.startsWith("/__qa/")){
                    String key=r.getHeader("X-QA-Control");
                    if(!r.isSecure()||key==null||!MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),settings.getProperty("controlKey").getBytes(StandardCharsets.UTF_8))){s.setStatus(403);return;}
                    s.setContentType("application/json");
                    if(path.equals("/__qa/status")&&r.getMethod().equals("GET")){
                        new ObjectMapper().writeValue(s.getWriter(),Map.of("instance",settings.getProperty("instance")));return;
                    }
                    if(path.equals("/__qa/mail")&&r.getMethod().equals("GET")){
                        String token=MAIL.get(r.getParameter("email")+":"+r.getParameter("purpose"));
                        if(token==null){s.setStatus(404);return;}
                        new ObjectMapper().writeValue(s.getWriter(),Map.of("token",token));return;
                    }
                    if(path.equals("/__qa/stop")&&r.getMethod().equals("POST")){
                        s.setStatus(202);s.getWriter().write("{}");s.flushBuffer();
                        new Thread(()->{try{Thread.sleep(200);}catch(InterruptedException ignored){Thread.currentThread().interrupt();}context.close();},"p2-qa-stop").start();return;
                    }
                    s.setStatus(404);return;
                }
                if(!path.startsWith("/api/v2/")){s.setStatus(404);return;}
                chain.doFilter(request,response);
            };
            var bean=new FilterRegistrationBean<>(filter);bean.setOrder(Ordered.HIGHEST_PRECEDENCE);return bean;
        }
    }
}
