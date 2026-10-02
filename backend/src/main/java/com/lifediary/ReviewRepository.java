package com.lifediary;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface ReviewRepository extends JpaRepository<JournalEntry,Long> {
    Optional<JournalEntry> findByClientIdAndEventId(UUID clientId, Long eventId);
    List<JournalEntry> findByClientId(UUID clientId);
    void deleteByClientIdAndEventId(UUID clientId, Long eventId);
}

