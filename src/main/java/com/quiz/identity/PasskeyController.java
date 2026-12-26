package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.RefreshCookies;
import com.quiz.identity.AuthDtos.AuthResponse;
import com.quiz.identity.AuthService.Session;
import com.quiz.identity.PasskeyService.AuthenticationOptions;
import com.quiz.identity.PasskeyService.Passkey;
import com.quiz.identity.PasskeyService.RegistrationOptions;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.List;

/** Passkeys (api/openapi.yaml, tag "Passkeys"). */
@RestController
public class PasskeyController {

    public record PasskeyRegistrationRequest(@NotBlank @Size(max = 64) String ceremonyId,
                                             @Size(max = 60) String label,
                                             @NotNull JsonNode credential) {
    }

    public record PasskeyAuthenticationRequest(@NotBlank @Size(max = 64) String ceremonyId,
                                               @NotNull JsonNode credential) {
    }

    private final PasskeyService passkeys;
    private final RefreshCookies cookies;
    private final DeviceCookies devices;

    public PasskeyController(PasskeyService passkeys, RefreshCookies cookies, DeviceCookies devices) {
        this.devices = devices;
        this.passkeys = passkeys;
        this.cookies = cookies;
    }

    @PostMapping("/passkeys/registration/options")
    @PreAuthorize("hasRole('STUDENT')")
    public RegistrationOptions registrationOptions(@AuthenticationPrincipal Jwt jwt, HttpServletRequest req,
                                                   HttpServletResponse res) {
        return passkeys.registrationOptions(studentId(jwt), devices.hash(req, res));
    }

    @PostMapping("/passkeys/registration")
    @PreAuthorize("hasRole('STUDENT')")
    public AuthResponse register(@Valid @RequestBody PasskeyRegistrationRequest body, @AuthenticationPrincipal Jwt jwt,
                                 HttpServletRequest req, HttpServletResponse res) {
        Session session = passkeys.register(studentId(jwt), body.ceremonyId(), body.label(),
                body.credential().toString(), devices.hash(req, res));
        cookies.set(req, res, session.refreshToken());
        return session.body();
    }

    @PostMapping("/passkeys/authentication/options")
    public AuthenticationOptions authenticationOptions() {
        return passkeys.authenticationOptions();
    }

    @PostMapping("/passkeys/authentication")
    public AuthResponse authenticate(@Valid @RequestBody PasskeyAuthenticationRequest body,
                                     HttpServletRequest req, HttpServletResponse res) {
        Session session = passkeys.authenticate(body.ceremonyId(), body.credential().toString(),
                devices.hash(req, res));
        cookies.set(req, res, session.refreshToken());
        return session.body();
    }

    @GetMapping("/students/me/passkeys")
    @PreAuthorize("hasRole('STUDENT')")
    public List<Passkey> mine(@AuthenticationPrincipal Jwt jwt) {
        return passkeys.list(studentId(jwt));
    }

    @DeleteMapping("/students/me/passkeys/{passkeyId}")
    @PreAuthorize("hasRole('STUDENT')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable String passkeyId, @AuthenticationPrincipal Jwt jwt) {
        long studentId = studentId(jwt);
        // only a passkey-verified session: a Google-only one (e.g. a stolen Google account) mustn't clear passkeys
        if (!Boolean.TRUE.equals(jwt.getClaimAsBoolean("pkv"))) {
            throw ApiException.forbidden("passkey_required", "Sign in with one of your passkeys to remove a device.");
        }
        passkeys.remove(studentId, id(passkeyId));
    }

    private static long id(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw ApiException.notFound("passkey_not_found", "No such passkey.");
        }
    }

    static long studentId(Jwt jwt) {
        if (!AuthService.OWNER_STUDENT.equals(jwt.getClaimAsString("typ"))) {
            throw ApiException.forbidden("forbidden", "Only students can do this.");
        }
        try {
            return Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
    }
}
