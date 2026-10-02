package com.lifediary;

import jakarta.persistence.*;
import java.time.*;
import java.util.UUID;

@Entity
@Table(name="event_reviews", uniqueConstraints=@UniqueConstraint(columnNames={"clientId","eventId"}))
public class JournalEntry {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
    @Column(nullable=false) public UUID clientId;
    @Column(nullable=false) public Long eventId;
    @Enumerated(EnumType.STRING) @Column(nullable=false) public Mood mood;
    @Column(length=4000, nullable=false) public String quickMemo;
    public Instant createdAt;
    public Instant updatedAt;
    public enum Mood { POSITIVE, NEUTRAL, NEGATIVE }
    @PrePersist void created() { createdAt = Instant.now(); updatedAt = createdAt; }
    @PreUpdate void updated() { updatedAt = Instant.now(); }
}

