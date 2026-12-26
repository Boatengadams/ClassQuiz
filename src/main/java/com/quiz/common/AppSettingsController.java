package com.quiz.common;

import com.quiz.common.AppSettings.View;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** B63: the admin's settings page. Admin only. */
@RestController
@PreAuthorize("hasRole('ADMIN')")
public class AppSettingsController {

    public record AppSettingUpdate(@NotNull Integer value, @NotBlank @Size(min = 3, max = 300) String reason) {
    }

    private final AppSettings settings;

    public AppSettingsController(AppSettings settings) {
        this.settings = settings;
    }

    @GetMapping("/admin/settings")
    public List<View> list() {
        return settings.list();
    }

    @PutMapping("/admin/settings/{name}")
    public View update(@PathVariable String name, @Valid @RequestBody AppSettingUpdate body,
                       @AuthenticationPrincipal Jwt jwt) {
        long adminId;
        try {
            adminId = Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
        return settings.update(adminId, name, body.value(), body.reason());
    }
}
