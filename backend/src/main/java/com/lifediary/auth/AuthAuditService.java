package com.lifediary.auth;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.*;
import java.util.UUID;

@Service
public class AuthAuditService {
    private final AuditRepository repository;
    private final Clock clock;
    public AuthAuditService(AuditRepository repository,Clock clock){this.repository=repository;this.clock=clock;}
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void record(String event,UUID userId,UUID sessionId,String outcome){
        var record=new AuthModels.Audit();record.id=UUID.randomUUID();record.occurredAt=clock.instant();
        record.event=event;record.userId=userId;record.sessionId=sessionId;record.outcome=outcome;
        repository.save(record);
    }
}
