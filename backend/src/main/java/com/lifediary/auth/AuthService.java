package com.lifediary.auth;

import org.springframework.stereotype.Service;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import static com.lifediary.auth.AuthModels.*;

@Service
public class AuthService {
    public record Identity(UUID userId,UUID sessionId,String channel) {}
    public record Me(UUID id,String email,boolean verified) {}
    public record SessionView(UUID id,String channel,Instant createdAt,Instant lastUsedAt,Instant expiresAt,boolean revoked) {}
    public static final class Tokens {
        public final String accessToken,refreshToken;public final long expiresIn=600;
        Tokens(String access,String refresh){accessToken=access;refreshToken=refresh;}
        @Override public String toString(){return "Tokens[REDACTED]";}
    }
    private final AccountRepository accounts;private final SessionRepository sessions;private final TokenRepository tokens;
    private final OneTimeRepository oneTimes;private final PasswordEncoder passwords;private final AuthMail mail;
    private final AuthAuditService audit;private final Clock clock;private final String dummyHash;
    public AuthService(AccountRepository a,SessionRepository s,TokenRepository t,OneTimeRepository o,PasswordEncoder p,AuthMail m,AuthAuditService audit,Clock c){
        accounts=a;sessions=s;tokens=t;oneTimes=o;passwords=p;mail=m;this.audit=audit;clock=c;dummyHash=p.encode(TokenSecrets.create());
    }
    public static String email(String value){return value.strip().toLowerCase(Locale.ROOT);}
    private void password(String value){if(value==null||value.length()<15||value.length()>128)throw new AuthFailure(400,"PASSWORD_LENGTH");}
    private AuthFailure invalid(){return new AuthFailure(401,"INVALID_CREDENTIALS");}
    private Account lock(UUID id){var a=accounts.lock(id).orElseThrow(this::invalid);em.refresh(a);return a;}
    @Transactional
    public void register(String email,String password){
        password(password);String normalized=email(email);
        // Hash even for existing addresses to avoid a fast existence oracle; do not modify their credentials.
        String hash=passwords.encode(password);
        if(accounts.findByEmail(normalized).isPresent()){audit.record("REGISTER",null,null,"ACCEPTED");return;}
        var a=new Account();a.id=UUID.randomUUID();a.email=normalized;a.passwordHash=hash;a.createdAt=clock.instant();accounts.saveAndFlush(a);
        send(a,"VERIFY",Duration.ofHours(24));audit.record("REGISTER",a.id,null,"ACCEPTED");
    }
    private void send(Account account,String kind,Duration duration){
        var raw=TokenSecrets.create();var t=new OneTime();t.hash=TokenSecrets.hash(raw);t.userId=account.id;t.kind=kind;t.expiresAt=clock.instant().plus(duration);
        oneTimes.saveAndFlush(t);mail.deliver(account.email,kind,raw);
    }
    /** Duplicate registration never changes credentials. Recovery requires fresh mailbox proof. */
    @Transactional
    public void resendVerification(String email){
        var found=accounts.findByEmail(email(email));
        if(found.isPresent()){
            var a=lock(found.get().id);
            if(a.enabled&&!a.verified){
                invalidateVerification(a.id);
                send(a,"VERIFY_RECOVERY",Duration.ofHours(24));
            }
        }
        audit.record("VERIFY_RESEND",null,null,"ACCEPTED");
    }
    private void invalidateVerification(UUID userId){
        oneTimes.findByUserId(userId).stream()
            .filter(t->t.kind.equals("VERIFY")||t.kind.equals("VERIFY_RECOVERY"))
            .forEach(t->t.consumed=true);
    }
    @Transactional(noRollbackFor=AuthFailure.class)
    public void recoverVerification(String raw,String next){
        password(next);
        var initial=oneTimes.findById(TokenSecrets.hash(raw)).orElseThrow(this::invalid);
        var a=lock(initial.userId);var t=reloadOne(initial.hash);
        if(!a.enabled||a.verified||t.consumed||!t.kind.equals("VERIFY_RECOVERY")||!t.expiresAt.isAfter(clock.instant()))throw invalid();
        a.passwordHash=passwords.encode(next);a.verified=true;
        revokeAll(a.id);
        audit.record("VERIFY_RECOVERY",a.id,null,"SUCCESS");
    }
    @Transactional(noRollbackFor=AuthFailure.class)
    public void verify(String raw){
        var t=oneTimes.findById(TokenSecrets.hash(raw)).orElseThrow(this::invalid);var a=lock(t.userId);
        // Refresh under the account lock so concurrent consumers cannot both succeed.
        oneTimes.flush();
        var current=reloadOne(t.hash);
        if(!a.enabled||current.consumed||!current.kind.equals("VERIFY")||!current.expiresAt.isAfter(clock.instant()))throw invalid();
        invalidateVerification(a.id);a.verified=true;audit.record("EMAIL_VERIFY",a.id,null,"SUCCESS");
    }
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager em;
    private OneTime reloadOne(String hash){var t=oneTimes.findById(hash).orElseThrow(this::invalid);em.refresh(t);return t;}
    private Token reloadToken(String hash){var t=tokens.findById(hash).orElseThrow(this::invalid);em.refresh(t);return t;}
    @Transactional(noRollbackFor=AuthFailure.class)
    public Tokens login(String email,String password,String channel){
        var found=accounts.findByEmail(email(email));
        Account a=found.isPresent()?lock(found.get().id):null;
        boolean valid=passwords.matches(password,a==null?dummyHash:a.passwordHash);
        if(!valid||a==null||!a.verified||!a.enabled){audit.record("LOGIN",a==null?null:a.id,null,"DENIED");throw invalid();}
        var s=new Session();s.id=UUID.randomUUID();s.userId=a.id;s.channel=channel;s.createdAt=clock.instant();s.lastUsedAt=s.createdAt;s.expiresAt=s.createdAt.plus(Duration.ofDays(30));sessions.save(s);
        audit.record("LOGIN",a.id,s.id,"SUCCESS");return issue(s);
    }
    private Tokens issue(Session s){
        String access=TokenSecrets.create(),refresh=TokenSecrets.create();
        saveToken(access,s,"ACCESS",clock.instant().plusSeconds(600));
        saveToken(refresh,s,"REFRESH",min(s.expiresAt,clock.instant().plus(Duration.ofDays(7))));
        return new Tokens(access,refresh);
    }
    private Instant min(Instant a,Instant b){return a.isBefore(b)?a:b;}
    private void saveToken(String raw,Session s,String kind,Instant expiry){var t=new Token();t.hash=TokenSecrets.hash(raw);t.sessionId=s.id;t.kind=kind;t.expiresAt=expiry;tokens.save(t);}
    @Transactional(noRollbackFor=AuthFailure.class)
    public Tokens refresh(String raw,String channel){
        String hash=TokenSecrets.hash(raw);var initial=tokens.findById(hash).orElseThrow(this::invalid);
        var initialSession=sessions.findById(initial.sessionId).orElseThrow(this::invalid);var a=lock(initialSession.userId);
        var t=reloadToken(hash);var s=sessions.findById(t.sessionId).orElseThrow(this::invalid);em.refresh(s);
        if(!t.kind.equals("REFRESH")||!s.channel.equals(channel)||!a.enabled||!a.verified||s.revoked||!s.expiresAt.isAfter(clock.instant()))throw invalid();
        if(t.consumed){s.revoked=true;audit.record("REFRESH_REUSE",a.id,s.id,"REVOKED");throw invalid();}
        if(!t.expiresAt.isAfter(clock.instant()))throw invalid();
        t.consumed=true;s.lastUsedAt=clock.instant();audit.record("REFRESH",a.id,s.id,"SUCCESS");return issue(s);
    }
    @Transactional(readOnly=true)
    public Identity authenticate(String raw,String channel){
        var t=tokens.findById(TokenSecrets.hash(raw)).orElseThrow(this::invalid);
        var s=sessions.findById(t.sessionId).orElseThrow(this::invalid);var a=accounts.findById(s.userId).orElseThrow(this::invalid);
        if(!t.kind.equals("ACCESS")||!t.expiresAt.isAfter(clock.instant())||s.revoked||!s.expiresAt.isAfter(clock.instant())||!s.channel.equals(channel)||!a.enabled||!a.verified)throw invalid();
        return new Identity(a.id,s.id,channel);
    }
    @Transactional public void logout(Identity who,boolean all){lock(who.userId());for(var s:sessions.findByUserId(who.userId()))if(all||s.id.equals(who.sessionId()))s.revoked=true;audit.record(all?"LOGOUT_ALL":"LOGOUT",who.userId(),who.sessionId(),"SUCCESS");}
    @Transactional public void revoke(Identity who,UUID sessionId){lock(who.userId());var s=sessions.findById(sessionId).filter(x->x.userId.equals(who.userId())).orElseThrow(()->new AuthFailure(404,"NOT_FOUND"));s.revoked=true;audit.record("SESSION_REVOKE",who.userId(),s.id,"SUCCESS");}
    public Me me(Identity who){var a=accounts.findById(who.userId()).orElseThrow(this::invalid);return new Me(a.id,a.email,a.verified);}
    public List<SessionView> sessions(Identity who){return sessions.findByUserId(who.userId()).stream().map(s->new SessionView(s.id,s.channel,s.createdAt,s.lastUsedAt,s.expiresAt,s.revoked)).toList();}
    private void revokeAll(UUID userId){sessions.findByUserId(userId).forEach(s->s.revoked=true);oneTimes.findByUserId(userId).forEach(t->t.consumed=true);}
    @Transactional(noRollbackFor=AuthFailure.class)
    public void changePassword(Identity who,String current,String next){
        password(next);var a=lock(who.userId());if(!passwords.matches(current,a.passwordHash)){audit.record("PASSWORD_CHANGE",a.id,who.sessionId(),"DENIED");throw invalid();}
        a.passwordHash=passwords.encode(next);revokeAll(a.id);audit.record("PASSWORD_CHANGE",a.id,who.sessionId(),"SUCCESS");
    }
    @Transactional public void requestReset(String email){
        var found=accounts.findByEmail(email(email));
        if(found.isPresent()){var a=lock(found.get().id);if(a.enabled&&a.verified){send(a,"RESET",Duration.ofMinutes(15));audit.record("RESET_REQUEST",a.id,null,"ACCEPTED");}}
    }
    @Transactional(noRollbackFor=AuthFailure.class)
    public void reset(String raw,String next){
        password(next);var initial=oneTimes.findById(TokenSecrets.hash(raw)).orElseThrow(this::invalid);var a=lock(initial.userId);var t=reloadOne(initial.hash);
        if(!a.enabled||!a.verified||t.consumed||!t.kind.equals("RESET")||!t.expiresAt.isAfter(clock.instant()))throw invalid();
        a.passwordHash=passwords.encode(next);revokeAll(a.id);audit.record("PASSWORD_RESET",a.id,null,"SUCCESS");
    }
}
