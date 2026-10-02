package com.lifediary;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class AiChatPolicyTest {
    @Test void discussionDoesNotAuthorizeScheduleChanges() {
        assertFalse(AiChatPolicy.scheduleRequest("다음 일정은 이번주 일요일 16-18시가 될거같아!"));
        assertFalse(AiChatPolicy.scheduleRequest("일정 추가하지 말고 이야기만 들어줘"));
        assertFalse(AiChatPolicy.scheduleRequest("추가해달라는 건 아니야"));
        assertTrue(AiChatPolicy.scheduleRequest("일요일 16-18시 테니스 추가해줘"));
        assertTrue(AiChatPolicy.scheduleRequest("그 일정 수정해 주세요"));
    }
}
