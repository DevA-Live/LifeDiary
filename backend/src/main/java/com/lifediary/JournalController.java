package com.lifediary;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api")
public class JournalController {
    private final ScheduleRepository schedules;
    private final ReviewRepository reviews;
    private final DiaryRepository diaries;
    public JournalController(ScheduleRepository schedules, ReviewRepository reviews, DiaryRepository diaries) {
        this.schedules=schedules; this.reviews=reviews; this.diaries=diaries;
    }
    public record ReviewInput(@NotNull JournalEntry.Mood mood, @NotNull @Size(max=4000) String quickMemo) {}
    public record DiaryInput(@NotBlank @Size(max=200) String title, @NotBlank @Size(max=12000) String content,
        JournalEntry.Mood mood, boolean generatedByAi) {}
    private void owned(UUID client, Long event) {
        if (schedules.findByIdAndClientId(event,client).isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    @GetMapping("/schedules/{id}/review")
    public Map<String,Object> review(@RequestHeader("X-Client-Id") UUID client, @PathVariable Long id) {
        owned(client,id);
        return Map.of("review", reviews.findByClientIdAndEventId(client,id).<Object>map(x->x).orElse(Collections.emptyMap()));
    }
    @PutMapping("/schedules/{id}/review") @Transactional
    public JournalEntry saveReview(@RequestHeader("X-Client-Id") UUID client, @PathVariable Long id, @Valid @RequestBody ReviewInput input) {
        owned(client,id);
        var review = reviews.findByClientIdAndEventId(client,id).orElseGet(JournalEntry::new);
        review.clientId=client; review.eventId=id; review.mood=input.mood(); review.quickMemo=input.quickMemo().strip();
        return reviews.saveAndFlush(review);
    }
    @GetMapping("/diaries")
    public List<Diary> diaries(@RequestHeader("X-Client-Id") UUID client,
        @RequestParam(defaultValue="") String q) {
        var term=q.strip().toLowerCase(Locale.ROOT);
        return diaries.findByClientIdOrderByDateDesc(client).stream().filter(d -> term.isEmpty() ||
            d.title.toLowerCase(Locale.ROOT).contains(term) || d.content.toLowerCase(Locale.ROOT).contains(term) ||
            d.date.toString().contains(term)).toList();
    }
    @GetMapping("/diaries/{date}")
    public Diary diary(@RequestHeader("X-Client-Id") UUID client, @PathVariable LocalDate date) {
        return diaries.findByClientIdAndDate(client,date).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
    @PutMapping("/diaries/{date}") @Transactional
    public Diary saveDiary(@RequestHeader("X-Client-Id") UUID client, @PathVariable LocalDate date, @Valid @RequestBody DiaryInput input) {
        var diary=diaries.findByClientIdAndDate(client,date).orElseGet(Diary::new);
        diary.clientId=client; diary.date=date; diary.title=input.title().strip(); diary.content=input.content().strip();
        diary.mood=input.mood(); diary.generatedByAi=input.generatedByAi();
        return diaries.saveAndFlush(diary);
    }
    @DeleteMapping("/diaries/{date}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void deleteDiary(@RequestHeader("X-Client-Id") UUID client, @PathVariable LocalDate date) {
        diaries.delete(diary(client,date));
    }
}

