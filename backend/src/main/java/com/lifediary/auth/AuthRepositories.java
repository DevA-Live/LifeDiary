package com.lifediary.auth;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.*;
import static com.lifediary.auth.AuthModels.*;

interface AccountRepository extends JpaRepository<Account,UUID> {
    Optional<Account> findByEmail(String email);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select a from AuthAccount a where a.id=:id")
    Optional<Account> lock(@Param("id") UUID id);
}
interface SessionRepository extends JpaRepository<Session,UUID> {
    List<Session> findByUserId(UUID userId);
}
interface TokenRepository extends JpaRepository<Token,String> {}
interface OneTimeRepository extends JpaRepository<OneTime,String> {
    List<OneTime> findByUserId(UUID userId);
}
interface AuditRepository extends JpaRepository<Audit,UUID> {}
