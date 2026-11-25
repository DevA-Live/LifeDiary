package com.lifediary.auth;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

final class TokenSecrets {
    private static final SecureRandom RANDOM=new SecureRandom();
    static String create(){var bytes=new byte[32];RANDOM.nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
    static String hash(String value){
        if(value==null||value.length()>256)throw new AuthFailure(401,"INVALID_CREDENTIALS");
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException("Digest unavailable");}
    }
}
