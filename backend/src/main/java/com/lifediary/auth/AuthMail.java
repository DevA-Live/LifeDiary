package com.lifediary.auth;

/** Production delivery must be explicitly configured; never log token-bearing messages. */
public interface AuthMail {
    void deliver(String email,String purpose,String token);
}
