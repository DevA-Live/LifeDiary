package com.lifediary.sync;
import com.fasterxml.jackson.databind.JsonNode;
import com.lifediary.auth.AuthService.Identity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
@RestController @RequestMapping("/api/v2/sync")
public class ScheduleSyncController {
 private final ScheduleSync service; public ScheduleSyncController(ScheduleSync service){this.service=service;}
 private void expected(Identity who,String account){if(account!=null&&!who.userId().toString().equals(account))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED,"SESSION_CHANGED");}
 @PostMapping("/push") public JsonNode push(@AuthenticationPrincipal Identity who,@RequestBody JsonNode op,@RequestHeader(value="X-Expected-Account",required=false)String account){expected(who,account);return service.push(who.userId(),op);}
 @GetMapping("/pull") public JsonNode pull(@AuthenticationPrincipal Identity who,@RequestParam(defaultValue="0")String cursor,@RequestHeader(value="X-Expected-Account",required=false)String account){expected(who,account);return service.pull(who.userId(),cursor);}
 @GetMapping("/operations/{id}") public JsonNode receipt(@AuthenticationPrincipal Identity who,@PathVariable UUID id){return service.receipt(who.userId(),id);}
}

