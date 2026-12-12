package com.quiz.identity;

import com.quiz.identity.AssistantService.Assistant;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** B46: the admin sees every teaching assistant and can remove any. */
@RestController
@RequestMapping("/admin/assistants")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAssistantController {

    private final AssistantService assistants;

    public AdminAssistantController(AssistantService assistants) {
        this.assistants = assistants;
    }

    @GetMapping
    public List<Assistant> list() {
        return assistants.all();
    }

    @DeleteMapping("/{assistantId}")
    public ResponseEntity<Void> remove(@PathVariable String assistantId, @AuthenticationPrincipal Jwt jwt) {
        assistants.adminRemove(AuthController.lecturerId(jwt), assistantId);
        return ResponseEntity.noContent().build();
    }
}
