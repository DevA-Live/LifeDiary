package com.lifediary;
import jakarta.persistence.*;
import java.time.Instant;
@Entity @Table(name="chat_messages")
public class ChatMessage {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
    @Column(nullable=false) public Long conversationId;
    @Column(nullable=false) public String role;
    @Column(nullable=false,columnDefinition="TEXT") public String content;
    public Instant createdAt=Instant.now();
}

