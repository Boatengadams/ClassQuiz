package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.Paging;
import com.quiz.common.Paging.Page;
import com.quiz.identity.StudentAdminService.Search;
import com.quiz.identity.StudentAdminService.StudentAccountStatus;
import com.quiz.identity.PasskeyService.Passkey;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Student accounts (api/openapi.yaml, tag "Admin"). Admins only. */
@RestController
@RequestMapping("/admin/students")
@PreAuthorize("hasRole('ADMIN')")
public class AdminStudentController {

    /** The admin's own sign-in password, asked every time (B44). Never logged, audited or kept. */
    public record AdminPasswordConfirm(@NotNull @Size(min = 1, max = 200) String password) {

        @Override
        public String toString() {
            return "AdminPasswordConfirm[password=***]";
        }
    }

    private final StudentAdminService admin;
    private final AuthService auth;

    public AdminStudentController(StudentAdminService admin, AuthService auth) {
        this.admin = admin;
        this.auth = auth;
    }

    @GetMapping
    public Page<StudentAccountStatus> search(@RequestParam(required = false) @Size(max = 100) String q,
                                             @RequestParam(defaultValue = "false") boolean refConflict,
                                             @RequestParam(defaultValue = "false") boolean locked,
                                             @RequestParam(defaultValue = "false") boolean alerts,
                                             @RequestParam(required = false) @Size(max = 20) String classId,
                                             @RequestParam(required = false) @Size(max = 20) String courseId,
                                             @RequestParam(defaultValue = "index") String sort,
                                             @RequestParam(defaultValue = "asc") String order,
                                             @RequestParam(defaultValue = "" + Paging.DEFAULT_LIMIT)
                                             @Min(1) @Max(Paging.MAX_LIMIT) int limit,
                                             @RequestParam(required = false) @Size(max = 600) String cursor) {
        return admin.search(new Search(q, refConflict, locked, alerts, classId, courseId, sort, order), limit,
                cursor);
    }

    @GetMapping("/{studentId}")
    public StudentDetail detail(@PathVariable String studentId) {
        return admin.detail(id(studentId));
    }

    @PostMapping("/{studentId}/unlink")
    public StudentAccountStatus unlink(@PathVariable String studentId, @Valid @RequestBody AdminPasswordConfirm body,
                                       @AuthenticationPrincipal Jwt jwt, HttpServletRequest req) {
        long adminId = confirmed(jwt, body, req);
        return admin.unlink(adminId, id(studentId));
    }

    @PostMapping("/{studentId}/link-code")
    @ResponseStatus(HttpStatus.CREATED)
    public StudentAdminService.LinkCode issueLinkCode(@PathVariable String studentId,
                                                      @Valid @RequestBody AdminPasswordConfirm body,
                                                      @AuthenticationPrincipal Jwt jwt, HttpServletRequest req) {
        long adminId = confirmed(jwt, body, req);
        return admin.issueLinkCode(adminId, id(studentId));
    }

    @PostMapping("/{studentId}/passkeys/reset")
    public StudentAccountStatus resetPasskeys(@PathVariable String studentId,
                                              @Valid @RequestBody AdminPasswordConfirm body,
                                              @AuthenticationPrincipal Jwt jwt, HttpServletRequest req) {
        long adminId = confirmed(jwt, body, req);
        return admin.resetPasskeys(adminId, id(studentId));
    }

    @GetMapping("/{studentId}/passkeys")
    public java.util.List<Passkey> passkeys(@PathVariable String studentId) {
        return admin.passkeys(id(studentId));
    }

    @PostMapping("/{studentId}/passkeys/{passkeyId}/remove")
    public StudentAccountStatus removePasskey(@PathVariable String studentId, @PathVariable String passkeyId,
                                              @Valid @RequestBody AdminPasswordConfirm body,
                                              @AuthenticationPrincipal Jwt jwt, HttpServletRequest req) {
        long adminId = confirmed(jwt, body, req);
        return admin.removePasskey(adminId, id(studentId), passkeyId(passkeyId));
    }

    /**
     * Checks the admin's own password before anything changes (outside the action's transaction, since the sign-in
     * throttle may wait). The client address only keys that throttle, as at /auth/login.
     */
    private long confirmed(Jwt jwt, AdminPasswordConfirm body, HttpServletRequest req) {
        long adminId = AuthController.lecturerId(jwt);
        auth.confirmPassword(adminId, body.password(), req.getRemoteAddr());
        return adminId;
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
