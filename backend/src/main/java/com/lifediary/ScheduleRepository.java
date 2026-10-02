package com.lifediary;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface ScheduleRepository extends JpaRepository<Schedule, Long> {
    List<Schedule> findByClientIdAndRoutineId(UUID clientId, Long routineId);
    List<Schedule> findByClientIdOrderByStartAtAsc(UUID clientId);
    Optional<Schedule> findByIdAndClientId(Long id, UUID clientId);
}
