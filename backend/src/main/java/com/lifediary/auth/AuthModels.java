package com.lifediary.auth;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** Persistence objects are never serialized as API responses. */
public final class AuthModels {
    private AuthModels() {}
    @Entity(name="AuthAccount") @Table(name="auth_accounts")
    public static class Account {
        @Id public UUID id;
        @Column(nullable=false,unique=true,length=254) public String email;
        @Column(nullable=false,length=512) public String passwordHash;
        public boolean verified;
        public boolean enabled=true;
        public Instant createdAt;
    }
    @Entity(name="AuthSession") @Table(name="auth_sessions",indexes=@Index(columnList="userId"))
    public static class Session {
        @Id public UUID id;
        @Column(nullable=false) public UUID userId;
        @Column(nullable=false) public String channel;
        public Instant createdAt;
        public Instant lastUsedAt;
        public Instant expiresAt;
        public boolean revoked;
    }
    @Entity(name="AuthToken") @Table(name="auth_tokens",indexes=@Index(columnList="sessionId"))
    public static class Token {
        @Id @Column(length=64) public String hash;
        @Column(nullable=false) public UUID sessionId;
        @Column(nullable=false) public String kind;
        public Instant expiresAt;
        public boolean consumed;
    }
    @Entity(name="AuthOneTime") @Table(name="auth_one_time",indexes=@Index(columnList="userId"))
    public static class OneTime {
        @Id @Column(length=64) public String hash;
        @Column(nullable=false) public UUID userId;
        @Column(nullable=false) public String kind;
        public Instant expiresAt;
        public boolean consumed;
    }
    @Entity(name="AuthAudit") @Table(name="auth_audit")
    public static class Audit {
        @Id public UUID id;
        public Instant occurredAt;
        public UUID userId;
        public UUID sessionId;
        @Column(nullable=false,length=48) public String event;
        @Column(nullable=false,length=32) public String outcome;
    }
    @Entity(name="AuthRate") @Table(name="auth_rate")
    public static class Rate {
        @Id @Column(length=64) public String id;
        public long windowStart;
        public int attempts;
    }
}
