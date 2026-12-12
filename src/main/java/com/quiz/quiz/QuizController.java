package com.quiz.quiz;

import com.quiz.quiz.QuizDtos.ApproveRequest;
import com.quiz.quiz.QuizDtos.Quiz;
import com.quiz.quiz.QuizDtos.QuizInput;
import com.quiz.quiz.QuizDtos.QuizSummary;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Quizzes (api/openapi.yaml, tag "Quizzes"). */
@RestController
@PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
public class QuizController {

    private final QuizService quizzes;

    public QuizController(QuizService quizzes) {
        this.quizzes = quizzes;
    }

    @GetMapping("/quizzes")
    public List<QuizSummary> list(@RequestParam(required = false) String courseId, @AuthenticationPrincipal Jwt jwt) {
        return quizzes.list(Me.of(jwt), courseId);
    }

    @PostMapping("/quizzes")
    @ResponseStatus(HttpStatus.CREATED)
    public Quiz create(@Valid @RequestBody QuizInput body, @AuthenticationPrincipal Jwt jwt) {
        return quizzes.create(Me.of(jwt), body);
    }

    @GetMapping("/quizzes/{quizId}")
    public Quiz get(@PathVariable String quizId, @AuthenticationPrincipal Jwt jwt) {
        return quizzes.get(Me.of(jwt), quizId);
    }

    @PutMapping("/quizzes/{quizId}")
    public Quiz update(@PathVariable String quizId, @Valid @RequestBody QuizInput body,
                       @AuthenticationPrincipal Jwt jwt) {
        return quizzes.update(Me.of(jwt), quizId, body);
    }

    @DeleteMapping("/quizzes/{quizId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String quizId, @AuthenticationPrincipal Jwt jwt) {
        quizzes.delete(Me.of(jwt), quizId);
    }

    @PostMapping("/quizzes/{quizId}/questions/approve")
    public Quiz approve(@PathVariable String quizId, @Valid @RequestBody ApproveRequest body,
                        @AuthenticationPrincipal Jwt jwt) {
        return quizzes.approve(Me.of(jwt), quizId, body);
    }
}
