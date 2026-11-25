package com.lifediary.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HexFormat;

@Service
public class AuthThrottle {
    private final JdbcTemplate jdbc;private final Clock clock;private final byte[] secret;
    private final AuthAuditService audit;
    public AuthThrottle(JdbcTemplate jdbc,Clock clock,AuthAuditService audit,@Value("${lifediary.auth.rate-secret}") String secret){
        if(secret.length()<32)throw new IllegalArgumentException("Rate limiter secret must be configured");
        this.jdbc=jdbc;this.clock=clock;this.audit=audit;this.secret=secret.getBytes(StandardCharsets.UTF_8);
    }
    private String key(String input){try {var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret,"HmacSHA256"));return HexFormat.of().formatHex(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException("Rate limiter unavailable");}}
    @Transactional(propagation=Propagation.REQUIRES_NEW,noRollbackFor=AuthFailure.class)
    public void check(String purpose,String identity,int limit,int seconds){
        String id=key(purpose+":"+identity);long now=clock.instant().getEpochSecond();
        try {jdbc.update("insert into auth_rate(id,window_start,attempts) values (?,?,0)",id,now);}catch(DuplicateKeyException ignored){}
        var row=jdbc.queryForMap("select window_start,attempts from auth_rate where id=? for update",id);
        long start=((Number)row.get("window_start")).longValue();int attempts=((Number)row.get("attempts")).intValue();
        if(now-start>=seconds){start=now;attempts=0;}
        attempts++;jdbc.update("update auth_rate set window_start=?,attempts=? where id=?",start,attempts,id);
        if(attempts>limit){audit.record("RATE_LIMIT",null,null,"DENIED");throw new AuthFailure(429,"TRY_LATER");}
    }
}
