package com.lifediary;
import jakarta.persistence.*;
import java.time.*;
import java.util.UUID;
@Entity
@Table(name="diaries", uniqueConstraints=@UniqueConstraint(columnNames={"clientId","date"}))
public class Diary {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
    @Column(nullable=false) public UUID clientId;
    @Column(nullable=false) public LocalDate date;
    @Column(nullable=false, length=200) public String title;
    @Column(nullable=false, columnDefinition="TEXT") public String content;
    @Enumerated(EnumType.STRING) public JournalEntry.Mood mood;
    public boolean generatedByAi;
    public Instant createdAt;
    public Instant updatedAt;
    @PrePersist void created() { createdAt = Instant.now(); updatedAt = createdAt; }
    @PreUpdate void updated() { updatedAt = Instant.now(); }
}

