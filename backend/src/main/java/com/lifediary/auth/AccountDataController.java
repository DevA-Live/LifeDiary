package com.lifediary.auth;

import com.lifediary.*;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static com.lifediary.auth.AuthService.Identity;

/** Reuse domain behavior; ownership comes exclusively from the authenticated server principal. */
@RestController @RequestMapping("/api/v2")
public class AccountDataController {
    private final ScheduleController schedules;private final JournalController journals;private final RoutineController routines;
    public AccountDataController(ScheduleController s,JournalController j,RoutineController r){schedules=s;journals=j;routines=r;}
    @GetMapping("/schedules") public Object schedules(@AuthenticationPrincipal Identity who){return schedules.list(who.userId());}
    @PostMapping("/schedules") @ResponseStatus(HttpStatus.CREATED)
    public Object create(@AuthenticationPrincipal Identity who,@Valid @RequestBody ScheduleController.Input in){return schedules.create(who.userId(),in);}
    @GetMapping("/schedules/{id}") public Object detail(@AuthenticationPrincipal Identity who,@PathVariable Long id){return schedules.detail(who.userId(),id);}
    @PutMapping("/schedules/{id}") public Object update(@AuthenticationPrincipal Identity who,@PathVariable Long id,@Valid @RequestBody ScheduleController.Input in){return schedules.update(who.userId(),id,in);}
    @DeleteMapping("/schedules/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Identity who,@PathVariable Long id){schedules.delete(who.userId(),id);}
    @GetMapping("/schedules/{id}/review") public Object review(@AuthenticationPrincipal Identity who,@PathVariable Long id){return journals.review(who.userId(),id);}
    @PutMapping("/schedules/{id}/review") public Object review(@AuthenticationPrincipal Identity who,@PathVariable Long id,@Valid @RequestBody JournalController.ReviewInput in){return journals.saveReview(who.userId(),id,in);}
    @GetMapping("/diaries") public Object diaries(@AuthenticationPrincipal Identity who,@RequestParam(defaultValue="") String q){return journals.diaries(who.userId(),q);}
    @GetMapping("/diaries/{date}") public Object diary(@AuthenticationPrincipal Identity who,@PathVariable LocalDate date){return journals.diary(who.userId(),date);}
    @PutMapping("/diaries/{date}") public Object diary(@AuthenticationPrincipal Identity who,@PathVariable LocalDate date,@Valid @RequestBody JournalController.DiaryInput in){return journals.saveDiary(who.userId(),date,in);}
    @DeleteMapping("/diaries/{date}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDiary(@AuthenticationPrincipal Identity who,@PathVariable LocalDate date){journals.deleteDiary(who.userId(),date);}
    @GetMapping("/routines") public Object routines(@AuthenticationPrincipal Identity who){return routines.list(who.userId());}
    @PostMapping("/routines") @ResponseStatus(HttpStatus.CREATED)
    public Object routine(@AuthenticationPrincipal Identity who,@Valid @RequestBody RoutineController.Input in){return routines.create(who.userId(),in);}
    @PutMapping("/routines/{id}") public Object routine(@AuthenticationPrincipal Identity who,@PathVariable Long id,@Valid @RequestBody RoutineController.Input in){return routines.update(who.userId(),id,in);}
    @DeleteMapping("/routines/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRoutine(@AuthenticationPrincipal Identity who,@PathVariable Long id){routines.delete(who.userId(),id);}
}
