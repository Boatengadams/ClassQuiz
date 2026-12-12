package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.Paging;
import com.quiz.common.Paging.Page;
import com.quiz.identity.StudentAdminService.StudentAccountStatus;
import com.quiz.identity.PasskeyService.Passkey;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Student accounts (api/openapi.yaml, tag "Admin"). Admins only. */
@RestController
@RequestMapping("/admin/students")
@PreAuthorize("hasRole('ADMIN')")
public class AdminStudentController {

    public record AdminReason(@NotBlank @Size(min = 5, max = 500) String reason) {
    }

    private final StudentAdminService admin;

    public AdminStudentController(StudentAdminService admin) {
        this.admin = admin;
    }

    @GetMapping
    public Page<StudentAccountStatus> search(@RequestParam(required = false) @Size(max = 100) String q,
                                             @RequestParam(defaultValue = "false") boolean refConflict,
                                             @RequestParam(defaultValue = "false") boolean locked,
                                             @RequestParam(defaultValue = "false") boolean alerts,
                                             @RequestParam(defaultValue = "" + Paging.DEFAULT_LIMIT)
                                             @Min(1) @Max(Paging.MAX_LIMIT) int limit,
                                             @RequestParam(required = false) @Size(max = 200) String cursor) {
        return admin.search(q, refConflict, locked, alerts, limit, cursor);
    }

    @PostMapping("/{studentId}/unlink")
    public StudentAccountStatus unlink(@PathVariable String studentId, @Valid @RequestBody AdminReason body,
                                       @AuthenticationPrincipal Jwt jwt) {
        return admin.unlink(AuthController.lecturerId(jwt), id(studentId), body.reason());
    }

    @PostMapping("/{studentId}/passkeys/reset")
    public StudentAccountStatus resetPasskeys(@PathVariable String studentId, @Valid @RequestBody AdminReason body,
                                              @AuthenticationPrincipal Jwt jwt) {
        return admin.resetPasskeys(AuthController.lecturerId(jwt), id(studentId), body.reason());
    }

    @GetMapping("/{studentId}/passkeys")
    public java.util.List<Passkey> passkeys(@PathVariable String studentId) {
        return admin.passkeys(id(studentId));
    }

    @PostMapping("/{studentId}/passkeys/{passkeyId}/remove")
    public StudentAccountStatus removePasskey(@PathVariable String studentId, @PathVariable String passkeyId,
                                              @Valid @RequestBody AdminReason body,
                                              @AuthenticationPrincipal Jwt jwt) {
        return admin.removePasskey(AuthController.lecturerId(jwt), id(studentId), passkeyId(passkeyId), body.reason());
    }

    private static long id(String studentId) {
        try {
            return Long.parseLong(studentId);
        } catch (NumberFormatException e) {
            throw ApiException.notFound("student_not_found", "No such student.");
        }
    }

    private static long passkeyId(String id) {
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException e) {
            throw ApiException.notFound("passkey_not_found", "No such passkey.");
        }
    }
}
