package com.lifediary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.*;
public interface ProposalRepository extends JpaRepository<AiProposal,Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<AiProposal> findByIdAndClientId(Long id, UUID clientId);
    List<AiProposal> findByConversationIdOrderByIdAsc(Long conversationId);
}

