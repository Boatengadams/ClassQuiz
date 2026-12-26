package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.identity.AuthDtos.StudentSettings;
import com.quiz.identity.AuthDtos.User;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** A signed-in student's own settings (B22). The student is the token's subject; no ID is ever read. */
@RestController
public class StudentSettingsController {

    private final AuthService auth;

    StudentSettingsController(AuthService auth) {
        this.auth = auth;
    }

    @PutMapping("/students/me/settings")
    @PreAuthorize("hasRole('STUDENT')")
    public User update(@Valid @RequestBody StudentSettings body, @AuthenticationPrincipal Jwt jwt) {
        if (!AuthService.OWNER_STUDENT.equals(jwt.getClaimAsString("typ"))) {
            throw ApiException.forbidden("forbidden", "Only students have this setting.");
        }
        long studentId;
        try {
            studentId = Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
        return auth.updateStudentSettings(studentId, Boolean.TRUE.equals(jwt.getClaimAsBoolean("pkv")),
                body.haptics(), body.sound());
    }
}
