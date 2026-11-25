package com.lifediary.auth;

import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import static com.lifediary.auth.AuthService.*;

@RestController @RequestMapping("/api/v2/auth")
public class AuthController {
    private final AuthService service; private final AuthThrottle throttle;
    public AuthController(AuthService service,AuthThrottle throttle){this.service=service;this.throttle=throttle;}
    // Never use generated record toString for credential-bearing DTOs.
    public static class EmailInput {
        @NotBlank @Email @Size(max=254) public String email;
        @Override public String toString(){return "AuthInput[REDACTED]";}
    }
    public static class Credentials extends EmailInput {@NotBlank @Size(max=128) public String password;}
    public static class TokenInput {
        @NotBlank @Size(max=128) public String token;
        @Override public String toString(){return "AuthInput[REDACTED]";}
    }
    public static class ResetInput extends TokenInput {@NotBlank @Size(min=15,max=128) public String password;}
    public static class ChangeInput {
        @NotBlank @Size(max=128) public String currentPassword;
        @NotBlank @Size(min=15,max=128) public String newPassword;
        @Override public String toString(){return "AuthInput[REDACTED]";}
    }
    private void limit(HttpServletRequest r,String purpose,String identity,int count){
        throttle.check(purpose+"_IP",r.getRemoteAddr(),60,900);
        if(identity!=null)throttle.check(purpose+"_IDENTITY",identity,count,900);
    }
    private void cookies(HttpServletResponse r,Tokens t){
        setCookie(r,AuthSecurity.ACCESS,t==null?"":t.accessToken,t==null?0:600);
        setCookie(r,AuthSecurity.REFRESH,t==null?"":t.refreshToken,t==null?0:604800);
    }
    private void setCookie(HttpServletResponse r,String name,String value,long age){
        r.addHeader(HttpHeaders.SET_COOKIE,ResponseCookie.from(name,value).secure(true).httpOnly(true).sameSite("Lax").path("/").maxAge(age).build().toString());
    }
    @PostMapping("/register") @ResponseStatus(HttpStatus.ACCEPTED)
    public void register(@Valid @RequestBody Credentials in,HttpServletRequest r){
        limit(r,"REGISTER",email(in.email),5);
        try{service.register(in.email,in.password);}
        catch(org.springframework.dao.DataIntegrityViolationException concurrentRegistration){/* Same generic response for a concurrent duplicate signup. */}
    }
    @PostMapping("/verify") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verify(@Valid @RequestBody TokenInput in,HttpServletRequest r){limit(r,"VERIFY",null,0);service.verify(in.token);}
    @PostMapping("/verify-resend") @ResponseStatus(HttpStatus.ACCEPTED)
    public void resend(@Valid @RequestBody EmailInput in,HttpServletRequest r){
        String identity=email(in.email);
        limit(r,"VERIFY_RESEND",identity,5);
        throttle.check("VERIFY_RESEND_COOLDOWN",identity,1,60);
        service.resendVerification(in.email);
    }
    @PostMapping("/verify-recovery") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void recover(@Valid @RequestBody ResetInput in,HttpServletRequest r){
        limit(r,"VERIFY_RECOVERY",null,0);service.recoverVerification(in.token,in.password);
    }
    @PostMapping("/reset-request") @ResponseStatus(HttpStatus.ACCEPTED)
    public void requestReset(@Valid @RequestBody EmailInput in,HttpServletRequest r){limit(r,"RESET",email(in.email),5);service.requestReset(in.email);}
    @PostMapping("/reset") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(@Valid @RequestBody ResetInput in,HttpServletRequest r){limit(r,"RESET_CONSUME",null,0);service.reset(in.token,in.password);}
    @PostMapping("/mobile/login")
    public Tokens mobileLogin(@Valid @RequestBody Credentials in,HttpServletRequest r){limit(r,"LOGIN",email(in.email),10);return service.login(in.email,in.password,"MOBILE");}
    @PostMapping("/web/login") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void webLogin(@Valid @RequestBody Credentials in,HttpServletRequest r,HttpServletResponse out){limit(r,"LOGIN",email(in.email),10);cookies(out,service.login(in.email,in.password,"WEB"));}
    @PostMapping("/mobile/refresh")
    public Tokens mobileRefresh(@Valid @RequestBody TokenInput in,HttpServletRequest r){limit(r,"REFRESH",null,0);return service.refresh(in.token,"MOBILE");}
    @PostMapping("/web/refresh") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void webRefresh(HttpServletRequest r,HttpServletResponse out){limit(r,"REFRESH",null,0);cookies(out,service.refresh(AuthSecurity.cookie(r,AuthSecurity.REFRESH),"WEB"));}
    @GetMapping("/web/csrf") public Map<String,String> csrf(CsrfToken token){return Map.of("token",token.getToken(),"headerName",token.getHeaderName());}
    @GetMapping("/me") public Me me(@AuthenticationPrincipal Identity who){return service.me(who);}
    @GetMapping("/sessions") public List<SessionView> sessions(@AuthenticationPrincipal Identity who){return service.sessions(who);}
    @DeleteMapping("/sessions/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal Identity who,@PathVariable UUID id){service.revoke(who,id);}
    @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@AuthenticationPrincipal Identity who,HttpServletResponse out){service.logout(who,false);if(who.channel().equals("WEB"))cookies(out,null);}
    @PostMapping("/logout-all") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logoutAll(@AuthenticationPrincipal Identity who,HttpServletResponse out){service.logout(who,true);if(who.channel().equals("WEB"))cookies(out,null);}
    @PostMapping("/password") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void password(@AuthenticationPrincipal Identity who,@Valid @RequestBody ChangeInput in,HttpServletRequest r,HttpServletResponse out){
        limit(r,"PASSWORD",who.userId().toString(),5);service.changePassword(who,in.currentPassword,in.newPassword);if(who.channel().equals("WEB"))cookies(out,null);
    }
}
