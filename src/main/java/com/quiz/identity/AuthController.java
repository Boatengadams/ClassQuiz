package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.RefreshCookies;
import com.quiz.identity.AuthDtos.AuthResponse;
import com.quiz.identity.AuthDtos.LoginRequest;
import com.quiz.identity.AuthDtos.PasswordChange;
import com.quiz.identity.AuthDtos.ProfileUpdate;
import com.quiz.identity.AuthDtos.SignupRequest;
import com.quiz.identity.AuthDtos.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Lecturer auth routes (api/openapi.yaml, tag "Lecturer auth"). */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService auth;
    private final RefreshCookies cookies;

    public AuthController(AuthService auth, RefreshCookies cookies) {
        this.auth = auth;
        this.cookies = cookies;
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse signup(@Valid @RequestBody SignupRequest body, HttpServletRequest req,
                               HttpServletResponse res) {
        return signedIn(auth.signup(body), req, res);
    }

    /** B46: is this invite for a lecturer or an assistant (and whose)? */
    public record InvitePreviewRequest(@NotBlank @Size(min = 20, max = 200) String inviteToken) {
    }

    @PostMapping("/invite-preview")
    public InviteService.InvitePreview previewInvite(@Valid @RequestBody InvitePreviewRequest body,
                                                     HttpServletRequest req) {
        return auth.previewInvite(body.inviteToken(), req.getRemoteAddr());
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest req, HttpServletResponse res) {
        return signedIn(auth.login(body, req.getRemoteAddr()), req, res);
    }

    @PostMapping("/refresh")
    public AuthResponse refresh(@CookieValue(name = RefreshCookies.NAME, required = false) String token,
                                HttpServletRequest req, HttpServletResponse res) {
        try {
            return signedIn(auth.refresh(token), req, res);
        } catch (ApiException e) {
            cookies.clear(req, res);
            throw e;
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@CookieValue(name = RefreshCookies.NAME, required = false) String token,
                                       HttpServletRequest req, HttpServletResponse res) {
        auth.logout(token);
        cookies.clear(req, res);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public User me(@AuthenticationPrincipal Jwt jwt) {
        if (AuthService.OWNER_STUDENT.equals(jwt.getClaimAsString("typ"))) {
            try {
                return auth.studentMe(Long.parseLong(jwt.getSubject()), Boolean.TRUE.equals(jwt.getClaimAsBoolean("pkv")));
            } catch (NumberFormatException e) {
                throw ApiException.unauthorized("unauthenticated", "Please sign in.");
            }
        }
        return auth.me(lecturerId(jwt));
    }

    @PutMapping("/profile")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public User updateProfile(@Valid @RequestBody ProfileUpdate body, @AuthenticationPrincipal Jwt jwt) {
        return auth.updateProfile(lecturerId(jwt), body.name());
    }

    @PutMapping("/password")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public AuthResponse changePassword(@Valid @RequestBody PasswordChange body, @AuthenticationPrincipal Jwt jwt,
                                       HttpServletRequest req, HttpServletResponse res) {
        return signedIn(auth.changePassword(lecturerId(jwt), body.currentPassword(), body.newPassword()), req, res);
    }

    private AuthResponse signedIn(AuthService.Session session, HttpServletRequest req, HttpServletResponse res) {
        if (session.refreshToken() != null) {
            cookies.set(req, res, session.refreshToken());
        }
        return session.body();
    }

    /** The lecturers-table id in a token; student tokens (B5) are not lecturers. */
    static long lecturerId(Jwt jwt) {
        if (!AuthService.OWNER_LECTURER.equals(jwt.getClaimAsString("typ"))) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
        try {
            return Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
    }
}
