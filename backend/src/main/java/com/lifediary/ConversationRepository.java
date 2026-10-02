package com.lifediary;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface ConversationRepository extends JpaRepository<Conversation,Long> {
    Optional<Conversation> findByIdAndClientId(Long id, UUID clientId);
    List<Conversation> findByClientIdOrderByCreatedAtDesc(UUID clientId);
}

