package com.lifediary.auth;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Clock;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.*;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class AuthSecurity {
    static final String ACCESS="__Host-ld_access", REFRESH="__Host-ld_refresh";
    static final Set<String> PUBLIC_ACTIONS=Set.of("register","verify","verify-resend","verify-recovery","reset-request","reset");
    static boolean publicRoute(HttpServletRequest r){
        String p=r.getRequestURI();
        if(r.getMethod().equals("GET"))return p.equals("/api/v2/auth/web/csrf");
        if(!r.getMethod().equals("POST"))return false;
        return PUBLIC_ACTIONS.stream().anyMatch(a->p.equals("/api/v2/auth/"+a)) ||
            Set.of("/api/v2/auth/mobile/login","/api/v2/auth/mobile/refresh","/api/v2/auth/web/login","/api/v2/auth/web/refresh").contains(p);
    }
    static String cookie(HttpServletRequest r,String name){
        if(r.getCookies()==null)return null;
        String value=null;
        for(var c:r.getCookies())if(c.getName().equals(name)){if(value!=null)throw new AuthFailure(400,"AMBIGUOUS_CREDENTIALS");value=c.getValue();}
        return value;
    }
    static boolean hasCookies(HttpServletRequest r){return cookie(r,ACCESS)!=null||cookie(r,REFRESH)!=null;}
    static boolean unsafe(HttpServletRequest r){return !Set.of("GET","HEAD","OPTIONS","TRACE").contains(r.getMethod());}
    static void error(HttpServletResponse response,int status,String code)throws IOException{
        response.setStatus(status);response.setContentType("application/json");response.setHeader("Cache-Control","no-store");
        response.getWriter().write("{\"code\":\""+code+"\"}");
    }
    @Bean @ConditionalOnMissingBean Clock clock(){return Clock.systemUTC();}
    @Bean PasswordEncoder passwordEncoder(){return new Argon2PasswordEncoder(16,32,1,19456,2);}
    @Bean @ConditionalOnMissingBean AuthMail authMail(){return (email,purpose,token)->{throw new AuthFailure(503,"MAIL_NOT_CONFIGURED");};}
    @Bean UserDetailsService noPasswordLogin(){return name->{throw new UsernameNotFoundException("UNSUPPORTED");};}

    @Bean SecurityFilterChain security(HttpSecurity http,AuthService service,AuthAuditService audit,
            @Value("${lifediary.auth.web-origin}") String origin)throws Exception{
        if(!origin.startsWith("https://")||origin.endsWith("/"))throw new IllegalArgumentException("HTTPS origin required");
        var repository=new CookieCsrfTokenRepository();repository.setCookieName("__Host-ld_csrf");repository.setCookiePath("/");
        repository.setCookieCustomizer(c->c.secure(true).httpOnly(false).sameSite("Lax"));
        http.sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(c->c.disable()).formLogin(c->c.disable()).httpBasic(c->c.disable()).logout(c->c.disable())
            .csrf(c->c.csrfTokenRepository(repository).csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                .requireCsrfProtectionMatcher(r->unsafe(r)&&(r.getHeader("Origin")!=null||hasCookies(r)||r.getRequestURI().contains("/auth/web/"))))
            .authorizeHttpRequests(a->a.requestMatchers(AuthSecurity::publicRoute).permitAll()
                .requestMatchers("/api/v2/**").authenticated().anyRequest().denyAll())
            .exceptionHandling(e->e.authenticationEntryPoint((r,s,x)->{audit.record("ACCESS_DENIED",null,null,"UNAUTHENTICATED");error(s,401,"UNAUTHENTICATED");})
                .accessDeniedHandler((r,s,x)->{audit.record("ACCESS_DENIED",null,null,"DENIED");error(s,403,"FORBIDDEN");}))
            .headers(h->h.contentSecurityPolicy(c->c.policyDirectives("default-src 'none'; frame-ancestors 'none'")))
            .addFilterBefore(new OncePerRequestFilter(){
                @Override protected void doFilterInternal(HttpServletRequest r,HttpServletResponse s,FilterChain chain)throws ServletException,IOException{
                    try{
                        if(!r.isSecure())throw new AuthFailure(400,"HTTPS_REQUIRED");
                        if(r.getContentLengthLong()>1048576)throw new AuthFailure(413,"REQUEST_TOO_LARGE");
                        String suppliedOrigin=r.getHeader("Origin"),header=r.getHeader("Authorization");
                        boolean cookies=hasCookies(r);
                        if(suppliedOrigin!=null&&!origin.equals(suppliedOrigin))throw new AuthFailure(403,"ORIGIN_DENIED");
                        if((header!=null&&cookies)||(r.getRequestURI().contains("/auth/mobile/")&&cookies)||
                            (r.getRequestURI().contains("/auth/web/")&&header!=null))throw new AuthFailure(400,"AMBIGUOUS_CREDENTIALS");
                        if(unsafe(r)&&(cookies||r.getRequestURI().contains("/auth/web/"))&&!origin.equals(suppliedOrigin))throw new AuthFailure(403,"ORIGIN_REQUIRED");
                        if(!publicRoute(r)){
                            String raw=header==null?cookie(r,ACCESS):header.startsWith("Bearer ")?header.substring(7):null;
                            if(header!=null&&raw==null)throw new AuthFailure(401,"INVALID_CREDENTIALS");
                            if(raw!=null){var who=service.authenticate(raw,header==null?"WEB":"MOBILE");
                                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(who,null,List.of()));}
                        }
                        chain.doFilter(r,s);
                    }catch(AuthFailure failure){audit.record("AUTH_REJECTED",null,null,"DENIED");error(s,failure.status,failure.code);}
                }
            },CsrfFilter.class);
        return http.build();
    }
}
