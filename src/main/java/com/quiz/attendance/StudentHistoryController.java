package com.quiz.attendance;

import com.quiz.attendance.StudentHistoryRepository.StudentCourse;
import com.quiz.attendance.StudentHistoryRepository.StudentQuiz;
import com.quiz.common.ApiException;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** A signed-in student's own courses and quizzes (B17). Read only; nothing new is stored. */
@RestController
public class StudentHistoryController {

    private final StudentHistoryRepository history;

    StudentHistoryController(StudentHistoryRepository history) {
        this.history = history;
    }

    @GetMapping("/students/me/courses")
    @PreAuthorize("hasRole('STUDENT')")
    public List<StudentCourse> courses(@AuthenticationPrincipal Jwt jwt) {
        return history.courses(student(jwt));
    }

    @GetMapping("/students/me/quizzes")
    @PreAuthorize("hasRole('STUDENT')")
    public List<StudentQuiz> quizzes(@AuthenticationPrincipal Jwt jwt) {
        return history.quizzes(student(jwt));
    }

    /** The caller, a student signed in with a passkey (as for check-in). */
    private static long student(Jwt jwt) {
        Who who = Who.of(jwt);
        if (!who.student()) {
            throw ApiException.forbidden("forbidden", "Only students have this page.");
        }
        if (!who.passkeyVerified()) {
            throw ApiException.forbidden("passkey_required", "Sign in with your passkey to see your courses.");
        }
        return who.id();
    }
}
