package com.lifediary.sync;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import java.util.Map;
/** Return errors directly: servlet /error redispatch must not turn sync conflicts into 401. */
@RestControllerAdvice(basePackageClasses=ScheduleSyncController.class)
public class SyncErrors {
 @ExceptionHandler(ResponseStatusException.class) ResponseEntity<?> domain(ResponseStatusException e){return ResponseEntity.status(e.getStatusCode()).header("Cache-Control","no-store").body(Map.of("code",e.getReason()==null?"SYNC_REJECTED":e.getReason()));}
 @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class}) ResponseEntity<?> input(Exception e){return ResponseEntity.badRequest().body(Map.of("code","INVALID_INPUT"));}
}
