package com.lifediary.auth;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

/** Never log exception messages, request bodies or rejected credential values. */
@RestControllerAdvice(basePackages="com.lifediary.auth")
public class AuthErrors {
    private final AuthAuditService audit;
    public AuthErrors(AuthAuditService audit){this.audit=audit;}
    @ExceptionHandler(AuthFailure.class) ResponseEntity<?> auth(AuthFailure e){audit.record("AUTH_REQUEST_REJECTED",null,null,"DENIED");return result(e.status,e.code);}
    @ExceptionHandler({MethodArgumentNotValidException.class,HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})
    ResponseEntity<?> input(Exception ignored){return result(400,"INVALID_INPUT");}
    @ExceptionHandler(ResponseStatusException.class) ResponseEntity<?> domain(ResponseStatusException e){
        if(e.getStatusCode().value()==404||e.getStatusCode().value()==403)audit.record("RESOURCE_ACCESS_REJECTED",null,null,"DENIED");
        return result(e.getStatusCode().value(),"REQUEST_REJECTED");
    }
    @ExceptionHandler(Exception.class) ResponseEntity<?> unexpected(Exception ignored){audit.record("REQUEST_FAILURE",null,null,"ERROR");return result(500,"INTERNAL_ERROR");}
    private ResponseEntity<?> result(int status,String code){return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of("code",code));}
}
