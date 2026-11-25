package com.lifediary.auth;
import com.lifediary.*;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static com.lifediary.auth.AuthService.Identity;

@RestController @RequestMapping("/api/v2/ai")
public class AccountAiController {
    private final AiController ai;private final DeviceAiController device;private final AuthThrottle throttle;
    public AccountAiController(AiController ai,DeviceAiController device,AuthThrottle throttle){this.ai=ai;this.device=device;this.throttle=throttle;}
    private void limit(Identity who){throttle.check("AI",who.userId().toString(),30,900);}
    @GetMapping("/conversations") public Object conversations(@AuthenticationPrincipal Identity who){return ai.list(who.userId());}
    @GetMapping("/conversations/{id}") public Object conversation(@AuthenticationPrincipal Identity who,@PathVariable Long id){return ai.conversation(who.userId(),id);}
    @PostMapping("/chat") public Object chat(@AuthenticationPrincipal Identity who,@Valid @RequestBody AiController.ChatInput in){limit(who);return ai.chat(who.userId(),in);}
    @PostMapping("/proposals/{id}/confirm") public Object confirm(@AuthenticationPrincipal Identity who,@PathVariable Long id,@Valid @RequestBody AiController.Confirm in)throws Exception{return ai.confirm(who.userId(),id,in);}
    @PostMapping("/diary-draft") public Object draft(@AuthenticationPrincipal Identity who,@Valid @RequestBody AiController.DraftInput in){limit(who);return ai.draft(who.userId(),in);}
    @PostMapping("/device/chat") public Object deviceChat(@AuthenticationPrincipal Identity who,@Valid @RequestBody DeviceAiController.Input in)throws Exception{limit(who);return device.chat(in);}
    @PostMapping("/device/draft") public Object deviceDraft(@AuthenticationPrincipal Identity who,@Valid @RequestBody DeviceAiController.Input in)throws Exception{limit(who);return device.draft(in);}
}
