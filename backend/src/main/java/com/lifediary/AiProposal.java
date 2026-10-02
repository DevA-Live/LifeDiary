package com.lifediary;
import jakarta.persistence.*;
import java.time.*;
import java.util.UUID;
@Entity @Table(name="ai_proposals")
public class AiProposal {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
    @Column(nullable=false) public UUID clientId;
    public Long conversationId;
    public String action;
    public Long eventId;
    public Instant expectedUpdatedAt;
    @Column(columnDefinition="TEXT") public String inputJson;
    public String state="PENDING";
    public Instant expiresAt=Instant.now().plusSeconds(900);
}

