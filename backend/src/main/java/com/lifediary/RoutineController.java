package com.lifediary;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
@RestController @RequestMapping("/api/routines")
public class RoutineController {
    private final RoutineRepository routines;
    private final ScheduleRepository schedules;
    private final ReviewRepository reviews;
    public RoutineController(RoutineRepository routines,ScheduleRepository schedules,ReviewRepository reviews) {
        this.routines=routines;this.schedules=schedules;this.reviews=reviews;
    }
    public record Input(@NotBlank @Size(max=200) String title,@Min(1) @Max(127) int daysMask,
        @Min(0) @Max(1439) int startMinute,@Min(1) @Max(2879) int endMinute,
        @NotNull LocalDate startsOn,@NotNull LocalDate endsOn,@NotBlank String zoneId,
        @Size(max=300) String location,@Size(max=4000) String memo,Schedule.Category category,boolean notificationEnabled) {}
    @GetMapping public List<WeeklyRoutine> list(@RequestHeader("X-Client-Id") UUID client) {return routines.findByClientIdOrderByIdAsc(client);}
    @PostMapping @ResponseStatus(HttpStatus.CREATED) @Transactional
    public WeeklyRoutine create(@RequestHeader("X-Client-Id") UUID client,@Valid @RequestBody Input input) {
        var r=new WeeklyRoutine();r.clientId=client;apply(r,input);routines.saveAndFlush(r);generate(r,Instant.now());return r;
    }
    @PutMapping("/{id}") @Transactional
    public WeeklyRoutine update(@RequestHeader("X-Client-Id") UUID client,@PathVariable Long id,@Valid @RequestBody Input input) {
        var r=owned(id,client);var now=Instant.now();apply(r,input);removeFuture(r,now);generate(r,now);return routines.save(r);
    }
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void delete(@RequestHeader("X-Client-Id") UUID client,@PathVariable Long id) {
        var r=owned(id,client);removeFuture(r,Instant.now());routines.delete(r);
    }
    private WeeklyRoutine owned(Long id,UUID client) {return routines.findByIdAndClientId(id,client).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));}
    private void apply(WeeklyRoutine r,Input i) {
        if(i.endMinute()<=i.startMinute()||i.endMinute()-i.startMinute()>1440||i.endsOn().isBefore(i.startsOn())||ChronoUnit.DAYS.between(i.startsOn(),i.endsOn())>730)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"시간 범위와 반복 기간(최대 2년)을 확인하세요.");
        try {ZoneId.of(i.zoneId());} catch(Exception e) {throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"올바른 시간대가 필요합니다.");}
        r.title=i.title().strip();r.daysMask=i.daysMask();r.startMinute=i.startMinute();r.endMinute=i.endMinute();
        r.startsOn=i.startsOn();r.endsOn=i.endsOn();r.zoneId=i.zoneId();r.location=i.location();r.memo=i.memo();
        r.category=i.category()==null?Schedule.Category.OTHER:i.category();r.notificationEnabled=i.notificationEnabled();
    }
    private void removeFuture(WeeklyRoutine r,Instant now) {
        for(var s:schedules.findByClientIdAndRoutineId(r.clientId,r.id)) {
            if(s.startAt!=null&&s.startAt.isAfter(now)&&s.status!=Schedule.Status.COMPLETED&&s.status!=Schedule.Status.CANCELED
                &&reviews.findByClientIdAndEventId(r.clientId,s.id).isEmpty()) schedules.delete(s);
        }
        schedules.flush();
    }
    private void generate(WeeklyRoutine r,Instant now) {
        var zone=ZoneId.of(r.zoneId);var retainedDates=new HashSet<LocalDate>();
        schedules.findByClientIdAndRoutineId(r.clientId,r.id).forEach(s->retainedDates.add(s.date));
        for(var day=r.startsOn;!day.isAfter(r.endsOn);day=day.plusDays(1)) {
            if((r.daysMask&(1<<(day.getDayOfWeek().getValue()-1)))==0||retainedDates.contains(day)) continue;
            var start=day.atStartOfDay().plusMinutes(r.startMinute);var end=day.atStartOfDay().plusMinutes(r.endMinute);
            if(zone.getRules().getValidOffsets(start).size()!=1||zone.getRules().getValidOffsets(end).size()!=1)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"반복 기간에 시간대 변경으로 모호한 시각이 있습니다.");
            if(!start.atZone(zone).toInstant().isAfter(now)) continue;
            var s=new Schedule();s.clientId=r.clientId;s.routineId=r.id;s.title=r.title;s.date=day;
            s.startAt=start.atZone(zone).toInstant();s.endAt=end.atZone(zone).toInstant();s.location=r.location;s.memo=r.memo;
            s.category=r.category;s.status=Schedule.Status.UPCOMING;s.notificationEnabled=r.notificationEnabled;schedules.save(s);
        }
    }
}
