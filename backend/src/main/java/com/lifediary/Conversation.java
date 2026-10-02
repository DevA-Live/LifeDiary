package com.lifediary;
import jakarta.persistence.*;
import java.time.*;
import java.util.UUID;
@Entity @Table(name="conversations")
public class Conversation {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
    @Column(nullable=false) public UUID clientId;
    @Enumerated(EnumType.STRING) @Column(nullable=false) public ContextType contextType;
    public Long eventId;
    @Column(nullable=false) public LocalDate date;
    @Column(nullable=false) public String zoneId;
    public Instant createdAt=Instant.now();
    public enum ContextType { CALENDAR, EVENT_REVIEW, DIARY, GENERAL }
}

