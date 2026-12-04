package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.Paging;
import com.quiz.common.Paging.Page;
import com.quiz.identity.InviteService.Invite;
import com.quiz.identity.InviteService.InviteCreated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Lecturer invites (api/openapi.yaml, tag "Admin"). Admins only. */
@RestController
@RequestMapping("/admin/invites")
@PreAuthorize("hasRole('ADMIN')")
public class AdminInviteController {

    public record InviteRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    private final InviteService invites;

    public AdminInviteController(InviteService invites) {
        this.invites = invites;
    }

    @GetMapping
    public Page<Invite> list(@RequestParam(required = false) String status,
                             @RequestParam(defaultValue = "" + Paging.DEFAULT_LIMIT)
                             @Min(1) @Max(Paging.MAX_LIMIT) int limit,
                             @RequestParam(required = false) @Size(max = 200) String cursor) {
        return invites.list(status, limit, cursor);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InviteCreated create(@Valid @RequestBody InviteRequest body, @AuthenticationPrincipal Jwt jwt) {
        return invites.create(AuthController.lecturerId(jwt), body.email());
    }

    @DeleteMapping("/{inviteId}")
    public ResponseEntity<Void> revoke(@PathVariable String inviteId, @AuthenticationPrincipal Jwt jwt) {
        long id;
        try {
            id = Long.parseLong(inviteId);
        } catch (NumberFormatException e) {
            throw ApiException.notFound("invite_not_found", "No such invite.");
        }
        invites.revoke(AuthController.lecturerId(jwt), id);
        return ResponseEntity.noContent().build();
    }
}
