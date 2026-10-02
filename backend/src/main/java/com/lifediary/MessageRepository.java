package com.lifediary;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface MessageRepository extends JpaRepository<ChatMessage,Long> {
    List<ChatMessage> findByConversationIdOrderByIdAsc(Long conversationId);
}

