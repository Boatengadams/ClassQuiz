package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.RefreshCookies;
import com.quiz.identity.AuthDtos.AuthResponse;
import com.quiz.identity.AuthService.Session;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Signs in as any seeded user without Google or a passkey, for the Playwright end-to-end tests. Exists only under
 * the {@code dev} profile: in every other profile the path is a 404.
 */
@Profile("dev")
@RestController
public class DevTestLoginController {

    public record DevTestLoginRequest(@NotNull @Pattern(regexp = "STUDENT|LECTURER|ADMIN") String role,
                                      @Size(max = 30) String indexNumber,
                                      @Size(max = 254) String email,
                                      Boolean passkeyVerified) {
    }

    private final AuthService auth;
    private final StudentRepository students;
    private final LecturerRepository lecturers;
    private final RefreshCookies cookies;

    public DevTestLoginController(AuthService auth, StudentRepository students, LecturerRepository lecturers,
                                  RefreshCookies cookies) {
        this.auth = auth;
        this.students = students;
        this.lecturers = lecturers;
        this.cookies = cookies;
    }

    @PostMapping("/dev/test-login")
    public AuthResponse login(@Valid @RequestBody DevTestLoginRequest body, HttpServletRequest req,
                              HttpServletResponse res) {
        Session session;
        if ("STUDENT".equals(body.role())) {
            var student = body.indexNumber() == null ? null
                    : students.findByIndex(body.indexNumber().trim()).filter(StudentRepository.Student::linked)
                    .orElse(null);
            if (student == null) {
                throw notFound();
            }
            session = auth.startStudentSession(student, body.passkeyVerified() == null || body.passkeyVerified());
        } else {
            var lecturer = body.email() == null ? null
                    : lecturers.findByEmail(AuthService.normaliseEmail(body.email()))
                    .filter(l -> l.role().equals(body.role())).orElse(null);
            if (lecturer == null) {
                throw notFound();
            }
            session = auth.devSession(lecturer);
        }
        cookies.set(req, res, session.refreshToken());
        return session.body();
    }

    private static ApiException notFound() {
        return ApiException.notFound("user_not_found", "No seeded user with that index or email.");
    }
}
