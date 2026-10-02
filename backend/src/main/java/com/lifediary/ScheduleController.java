package com.lifediary;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/schedules")
public class ScheduleController {
    private final ScheduleRepository repository;
    private final ReviewRepository reviews;
    public ScheduleController(ScheduleRepository repository, ReviewRepository reviews) { this.repository = repository; this.reviews = reviews; }
    public record Input(@NotBlank @Size(max=200) String title, Instant startAt, Instant endAt,
        LocalDate date, @Size(max=300) String location, @Size(max=4000) String memo,
        Schedule.Category category, Schedule.Status status, Boolean notificationEnabled) {}
    public record Output(Long id, String title, Instant startAt, Instant endAt, LocalDate date,
        String location, String memo, Schedule.Category category, Schedule.Status status,
        boolean notificationEnabled, Instant createdAt, Instant updatedAt, Long routineId) {
        static Output from(Schedule s) {
            var status = s.status == null ? Schedule.Status.UPCOMING : s.status;
            // Passing the end time does not mean the user has completed the event.
            if (status == Schedule.Status.UPCOMING && s.startAt != null && !s.startAt.isAfter(Instant.now())) status = Schedule.Status.IN_PROGRESS;
            return new Output(s.id, s.title, s.startAt, s.endAt, s.date, s.location, s.memo,
                s.category == null ? Schedule.Category.OTHER : s.category, status,
                Boolean.TRUE.equals(s.notificationEnabled), s.createdAt, s.updatedAt, s.routineId);
        }
    }
    @GetMapping
    public List<Output> list(@RequestHeader("X-Client-Id") UUID client) {
        return repository.findByClientIdOrderByStartAtAsc(client).stream().map(Output::from).toList();
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public Output create(@RequestHeader("X-Client-Id") UUID client, @Valid @RequestBody Input input) {
        var schedule = new Schedule(); schedule.clientId = client;
        apply(schedule, input); return Output.from(repository.save(schedule));
    }
    @GetMapping("/{id}")
    public Output detail(@RequestHeader("X-Client-Id") UUID client, @PathVariable Long id) { return Output.from(find(id, client)); }
    @PutMapping("/{id}") @Transactional
    public Output update(@RequestHeader("X-Client-Id") UUID client, @PathVariable Long id, @Valid @RequestBody Input input) {
        var schedule = find(id, client); apply(schedule, input); return Output.from(repository.save(schedule));
    }
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void delete(@RequestHeader("X-Client-Id") UUID client, @PathVariable Long id) {
        var event=find(id,client); reviews.deleteByClientIdAndEventId(client,id); repository.delete(event);
    }
    private Schedule find(Long id, UUID client) {
        return repository.findByIdAndClientId(id, client).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Schedule not found"));
    }
    private void apply(Schedule schedule, Input input) {
        if (input.startAt() == null && input.date() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "date is required for an untimed event");
        if (input.endAt() != null && (input.startAt() == null || !input.endAt().isAfter(input.startAt()))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "endAt must be after startAt");
        schedule.title = input.title().strip(); schedule.startAt = input.startAt(); schedule.endAt = input.endAt();
        schedule.date = input.date();
        schedule.location = input.location(); schedule.memo = input.memo();
        schedule.category = input.category() == null ? Schedule.Category.OTHER : input.category();
        schedule.status = input.status() == null ? Schedule.Status.UPCOMING : input.status();
        schedule.notificationEnabled = Boolean.TRUE.equals(input.notificationEnabled());
    }
}
