package com.lifediary;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
@Entity
@Table(name="schedules", indexes=@Index(name="idx_client_start", columnList="clientId,startAt"))
public class Schedule {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
    @Column(nullable=false) public UUID clientId;
    @Column(nullable=false, length=200) public String title;
    public Instant startAt;
    public Instant endAt;
    public LocalDate date;
    @Column(length=300) public String location;
    @Column(length=4000) public String memo;
    @Enumerated(EnumType.STRING) public Category category;
    @Enumerated(EnumType.STRING) public Status status;
    public Boolean notificationEnabled;
    public Instant createdAt;
    public Instant updatedAt;
    public Long routineId;
    public enum Category { SCHOOL, WORK, APPOINTMENT, EXERCISE, PERSONAL, OTHER }
    public enum Status { UPCOMING, IN_PROGRESS, COMPLETED, CANCELED }
    @PrePersist void created() { createdAt = Instant.now(); updatedAt = createdAt; }
    @PreUpdate void updated() { updatedAt = Instant.now(); }
    protected Schedule() {}
}
