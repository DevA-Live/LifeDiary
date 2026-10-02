package com.lifediary;
import org.springframework.data.jpa.repository.*;
import jakarta.persistence.LockModeType;
import java.util.*;
public interface RoutineRepository extends JpaRepository<WeeklyRoutine,Long> {
    List<WeeklyRoutine> findByClientIdOrderByIdAsc(UUID client);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<WeeklyRoutine> findByIdAndClientId(Long id,UUID client);
}
