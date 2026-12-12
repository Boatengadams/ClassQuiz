package com.quiz.push;

import com.quiz.common.ApiException;
import com.quiz.push.PushDtos.PushPublicKey;
import com.quiz.push.PushDtos.PushSubscription;
import com.quiz.push.PushDtos.PushSubscriptionRef;
import com.quiz.push.PushRepository.Owner;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Web push (B40): the public VAPID key, and each signed-in user's own device subscriptions. */
@RestController
public class PushController {

    private final PushService push;

    PushController(PushService push) {
        this.push = push;
    }

    @GetMapping("/push/public-key")
    public PushPublicKey publicKey() {
        return new PushPublicKey(push.publicKey().orElse(null));
    }

    @PostMapping("/push/subscriptions")
    @PreAuthorize("hasAnyRole('STUDENT', 'LECTURER', 'ADMIN')")
    public ResponseEntity<Void> subscribe(@Valid @RequestBody PushSubscription body, @AuthenticationPrincipal Jwt jwt) {
        push.subscribe(owner(jwt), body);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/push/subscriptions")
    @PreAuthorize("hasAnyRole('STUDENT', 'LECTURER', 'ADMIN')")
    public ResponseEntity<Void> unsubscribe(@Valid @RequestBody PushSubscriptionRef body,
                                            @AuthenticationPrincipal Jwt jwt) {
        push.unsubscribe(owner(jwt), body.endpoint());
        return ResponseEntity.noContent().build();
    }

    /** The caller from the token only: a student, or a lecturer/admin (both kept in {@code lecturers}). */
    static Owner owner(Jwt jwt) {
        String typ = jwt.getClaimAsString("typ");
        String role = jwt.getClaimAsString("role");
        long id;
        try {
            id = Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
        if ("STUDENT".equals(typ) && "STUDENT".equals(role)) {
            return new Owner("STUDENT", id);
        }
        if ("LECTURER".equals(typ) && ("LECTURER".equals(role) || "ADMIN".equals(role))) {
            return new Owner(role, id);
        }
        throw ApiException.unauthorized("unauthenticated", "Please sign in.");
    }
}
