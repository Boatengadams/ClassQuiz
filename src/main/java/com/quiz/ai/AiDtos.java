package com.quiz.ai;

import com.quiz.quiz.QuizDtos.QuizQuestion;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/** AI request and response bodies (api/openapi.yaml, tag "AI"). */
public final class AiDtos {

    private AiDtos() {
    }

    /** Multipart form fields. Exactly one of topic, notes and file (checked in the service). */
    public record AiQuestionsRequest(
            @NotBlank @Size(max = 20) String quizId,
            @Size(min = 2, max = 200) String topic,
            @Size(min = 20, max = 50_000) String notes,
            MultipartFile file,
            @NotNull @Min(1) @Max(20) Integer count,
            @NotNull @Pattern(regexp = "easy|medium|hard") String difficulty,
            @NotNull @Min(1) @Max(10) Integer laps,
            @NotNull @Min(5) @Max(300) Integer seconds,
            Boolean realWorld,
            @Pattern(regexp = "mixed|scenario|concept|calculation") String style,
            @Min(1) @Max(20) Integer perLap) {
    }

    /** B20: rewrite one draft, or make it harder or easier. */
    public record AiRewriteRequest(@NotNull @Pattern(regexp = "rewrite|harder|easier") String mode) {
    }

    public record AiRewriteResult(QuizQuestion question, AiUsage usage) {
    }

    public record AiUsage(String month, int used, int cap, int remaining, String resetsAt) {
    }

    public record AiGenerationResult(List<QuizQuestion> questions, AiUsage usage) {
    }
}
