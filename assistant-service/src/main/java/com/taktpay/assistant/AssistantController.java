package com.taktpay.assistant;

import com.taktpay.assistant.AssistantService.Answer;
import com.taktpay.common.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AssistantController {

    private final AssistantService assistant;

    AssistantController(AssistantService assistant) {
        this.assistant = assistant;
    }

    /** The size limit also limits what one question can cost us. */
    record ChatRequest(@NotBlank @Size(max = 1000) String message) {}

    @PostMapping("/api/assistant/chat")
    Answer chat(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ChatRequest request) {
        return assistant.ask(CurrentUser.from(jwt).id(), request.message());
    }
}
