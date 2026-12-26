package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.identity.PhoneChangeService.PhoneChange;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** B61: phone-change requests (student side under /passkeys, so the browser's cq_device cookie comes along). */
@RestController
public class PhoneChangeController {

    public record PhoneChangeRequest(@NotNull @Pattern(regexp = "lost|broken|new_phone|other") String reason,
                                     @Size(max = 300) String note) {
    }

    public record PhoneChangeDecision(@NotNull Boolean approve, @NotBlank @Size(min = 3, max = 300) String reason,
                                      @Size(max = 128) String password) {
    }

    private final PhoneChangeService service;
    private final DeviceCookies devices;
    private final AuthService auth;

    public PhoneChangeController(PhoneChangeService service, DeviceCookies devices, AuthService auth) {
        this.service = service;
        this.devices = devices;
        this.auth = auth;
    }

    @GetMapping("/passkeys/phone-change")
    @PreAuthorize("hasRole('STUDENT')")
    public PhoneChange mine(@AuthenticationPrincipal Jwt jwt) {
        return service.mine(studentId(jwt));
    }

    @PostMapping("/passkeys/phone-change")
    @PreAuthorize("hasRole('STUDENT')")
    @ResponseStatus(HttpStatus.CREATED)
    public PhoneChange request(@Valid @RequestBody PhoneChangeRequest body, @AuthenticationPrincipal Jwt jwt,
                               HttpServletRequest req, HttpServletResponse res) {
        return service.request(studentId(jwt), body.reason(), body.note(), devices.hash(req, res));
    }

    @GetMapping("/phone-changes")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public List<PhoneChange> list(@RequestParam(required = false) @Pattern(regexp = "pending|approved|refused|cancelled")
                                  String status, @AuthenticationPrincipal Jwt jwt) {
        return service.list(staffId(jwt), "ADMIN".equals(jwt.getClaimAsString("role")), status);
    }

    @PostMapping("/phone-changes/{requestId}/decision")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public PhoneChange decide(@PathVariable String requestId, @Valid @RequestBody PhoneChangeDecision body,
                              @AuthenticationPrincipal Jwt jwt, HttpServletRequest req) {
        long staff = staffId(jwt);
        if (body.approve()) {
            // approving resets a student's credentials: the approver confirms with their own password (throttled)
            auth.confirmPassword(staff, body.password() == null ? "" : body.password(), req.getRemoteAddr());
        }
        return service.decide(staff, "ADMIN".equals(jwt.getClaimAsString("role")), requestId, body.approve(),
                body.reason());
    }

    private static long studentId(Jwt jwt) {
        if (!"STUDENT".equals(jwt.getClaimAsString("typ"))) {
            throw ApiException.forbidden("forbidden", "Only students can do this.");
        }
        return parse(jwt);
    }

    private static long staffId(Jwt jwt) {
        if (!"LECTURER".equals(jwt.getClaimAsString("typ"))) {
            throw ApiException.forbidden("forbidden", "Only staff can do this.");
        }
        return parse(jwt);
    }

    private static long parse(Jwt jwt) {
        try {
            return Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
    }
}
