package com.lifediary;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;
public interface DiaryRepository extends JpaRepository<Diary,Long> {
    List<Diary> findByClientIdOrderByDateDesc(UUID clientId);
    Optional<Diary> findByClientIdAndDate(UUID clientId, LocalDate date);
}

