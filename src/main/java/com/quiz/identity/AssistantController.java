package com.quiz.identity;

import com.quiz.identity.AssistantService.Assistant;
import com.quiz.identity.AssistantService.AssistantInviteCreated;
import com.quiz.identity.AssistantService.AssistantList;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** B46: a lecturer's own teaching assistants. Lecturers only (not admins, not TAs). */
@RestController
@RequestMapping("/assistants")
@PreAuthorize("hasRole('LECTURER')")
public class AssistantController {

    public record AssistantInviteRequest(@NotBlank @Email @Size(max = 254) String email,
                                         @NotNull @Size(min = 1, max = 100) List<@NotBlank @Size(max = 20) String> courseIds) {
    }

    public record AssistantCourses(@NotNull @Size(max = 100) List<@NotBlank @Size(max = 20) String> courseIds) {
    }

    private final AssistantService assistants;

    public AssistantController(AssistantService assistants) {
        this.assistants = assistants;
    }

    @GetMapping
    public AssistantList list(@AuthenticationPrincipal Jwt jwt) {
        return assistants.list(AuthController.lecturerId(jwt));
    }

    public record AssistantExport(@NotNull Boolean mayExport) {
    }

    /** B65: let one of the caller's assistants download attendance exports, or not. */
    @PutMapping("/{assistantId}/export")
    public Assistant setExport(@PathVariable String assistantId, @Valid @RequestBody AssistantExport body,
                               @AuthenticationPrincipal Jwt jwt) {
        return assistants.setMayExport(AuthController.lecturerId(jwt), assistantId, body.mayExport());
    }

    @PostMapping("/invites")
    @ResponseStatus(HttpStatus.CREATED)
    public AssistantInviteCreated invite(@Valid @RequestBody AssistantInviteRequest body,
                                         @AuthenticationPrincipal Jwt jwt) {
        return assistants.invite(AuthController.lecturerId(jwt), body.email(), body.courseIds());
    }

    @DeleteMapping("/invites/{inviteId}")
    public ResponseEntity<Void> revokeInvite(@PathVariable String inviteId, @AuthenticationPrincipal Jwt jwt) {
        assistants.revokeInvite(AuthController.lecturerId(jwt), inviteId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{assistantId}/courses")
    public Assistant setCourses(@PathVariable String assistantId, @Valid @RequestBody AssistantCourses body,
                                @AuthenticationPrincipal Jwt jwt) {
        return assistants.setCourses(AuthController.lecturerId(jwt), assistantId, body.courseIds());
    }

    @DeleteMapping("/{assistantId}")
    public ResponseEntity<Void> remove(@PathVariable String assistantId, @AuthenticationPrincipal Jwt jwt) {
        assistants.remove(AuthController.lecturerId(jwt), assistantId);
        return ResponseEntity.noContent().build();
    }
}
