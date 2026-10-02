package com.lifediary;
import jakarta.persistence.*;
import java.time.*;
import java.util.UUID;
@Entity @Table(name="weekly_routines")
public class WeeklyRoutine {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
    @Column(nullable=false) public UUID clientId;
    public String title;
    public int daysMask;
    public int startMinute;
    public int endMinute;
    public LocalDate startsOn;
    public LocalDate endsOn;
    public String zoneId;
    public String location;
    @Column(length=4000) public String memo;
    @Enumerated(EnumType.STRING) public Schedule.Category category;
    public boolean notificationEnabled;
}
