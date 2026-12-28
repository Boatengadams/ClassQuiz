package com.quiz.quiz;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Quiz, play and run bodies (api/openapi.yaml). Records with explicit fields only. */
public final class QuizDtos {

    private QuizDtos() {
    }

    // ── quizzes (lecturer) ──

    public record LapSetting(@NotNull @Min(1) @Max(10) Integer lap, @Min(1) Integer questionsPerStudent) {
    }

    public record QuestionInput(@Size(max = 20) String id,
                                @NotNull @Min(1) @Max(10) Integer lap,
                                @Size(max = 100) String topic,
                                @NotBlank @Size(max = 2000) String text,
                                @NotNull @Size(min = 4, max = 4) List<@NotBlank @Size(max = 500) String> options,
                                @NotNull @Pattern(regexp = "[ABCD]") String correct,
                                @Size(max = 2000) String explanation,
                                @NotNull @Min(5) @Max(300) Integer seconds) {
    }

    public record QuizInput(@NotBlank @Size(max = 20) String courseId,
                            @NotBlank @Size(max = 200) String title,
                            @NotNull @Pattern(regexp = "draft|ready") String status,
                            @NotNull Boolean randomise,
                            Boolean instantFeedback,
                            @Pattern(regexp = "auto|lecturer") String lapMode,
                            @Pattern(regexp = "off|questions|end|both") String aiCoach,
                            @NotNull @Min(5) @Max(300) Integer defaultSeconds,
                            @NotNull @Size(min = 1, max = 10) List<@Valid @NotNull LapSetting> laps,
                            @NotNull @Size(max = 500) List<@Valid @NotNull QuestionInput> questions,
                            Integer version) {

        /** B22: left out means off. */
        boolean instantFeedbackOn() {
            return Boolean.TRUE.equals(instantFeedback);
        }

        /** B56: left out means {@code auto}. */
        String lapModeOrAuto() {
            return lapMode == null ? "auto" : lapMode;
        }

        /** B60: left out means {@code off}. */
        String aiCoachOrOff() {
            return aiCoach == null ? "off" : aiCoach;
        }
    }

    public record LapSummary(int lap, Integer questionsPerStudent, int questionCount, int approvedCount) {
    }

    public record QuizSummary(String id, String courseId, String courseCode, String title, String status,
                              boolean randomise, boolean instantFeedback, String lapMode, String aiCoach,
                              List<LapSummary> laps,
                              int questionCount, int draftCount, String updatedAt) {
    }

    public record QuizQuestion(String id, int lap, int position, String topic, String text, List<String> options,
                               String correct, String explanation, int seconds, String status,
                               boolean aiGenerated) {
    }

    public record Quiz(String id, String courseId, String courseCode, String title, String status, boolean randomise,
                       boolean instantFeedback, String lapMode, String aiCoach, List<LapSummary> laps, int questionCount,
                       int draftCount,
                       String updatedAt,
                       int defaultSeconds, int version, List<QuizQuestion> questions) {
    }

    public record ApproveRequest(@NotEmpty @Size(max = 500) List<@NotBlank @Size(max = 20) String> questionIds) {
    }

    // ── play (student) ──

    public record PlayState(String runId, String lectureSessionId, String title, String courseCode, String status,
                            int laps, int unlockedLap, String lapReleasedAt, List<Integer> answeredLaps,
                            boolean answersReleased) {
    }

    public record ServedQuestion(String id, int number, String topic, String text, List<String> options,
                                 int seconds) {
    }

    public record ServedLap(int lap, String servedAt, List<ServedQuestion> questions,
                            List<String> answeredQuestionIds) {
    }

    /** B57: one locked lap (base64url IV and AES-256-GCM ciphertext with its tag). */
    public record LapBundle(int lap, String iv, String data) {
    }

    /** B57: every lap of the lecture's quiz, locked. */
    public record LapBundles(String runId, List<LapBundle> laps) {
    }

    /** B57: the key that opens one lap, and when this student's time for it started. Never logged. */
    public record LapKey(int lap, String key, String servedAt, List<String> answeredQuestionIds) {

        @Override
        public String toString() {
            return "LapKey[lap=" + lap + "]";
        }
    }

    public record AnswerItem(@NotBlank @Size(max = 20) String questionId,
                             @Pattern(regexp = "[ABCD]") String option,
                             @Min(0) Integer elapsedMs) {
    }

    public record SubmitAnswersRequest(@NotNull @Size(min = 1, max = 50) List<@Valid @NotNull AnswerItem> answers) {
    }

    public record OwnRank(int rank, int correct, int total, long totalTimeMs, int change, boolean tied) {
    }

    public record RankRow(int rank, String displayName, int correct, int total, long totalTimeMs, boolean own) {
    }

    public record RankingSnapshot(String status, int studentCount, OwnRank own, List<RankRow> topTen,
                                  boolean answersReleased) {
    }

    /** B22: whether a stored answer was marked right. Never the correct option. */
    /**
     * B58: {@code correctOption} only ever for a question this student has answered, or whose time really ran out
     * (null otherwise, and then left out of the JSON).
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record AnswerResult(String questionId, boolean correct, String correctOption) {
    }

    /** {@code results} only when the run's quiz has instant feedback on (B22); otherwise the field is absent. */
    public record AnswerAck(List<String> acknowledged,
                            @JsonInclude(JsonInclude.Include.NON_NULL) List<AnswerResult> results,
                            RankingSnapshot ranking) {
    }

    public record TopicAccuracy(String topic, double accuracy) {
    }

    public record LapAccuracy(int lap, double accuracy) {
    }

    public record StudentResult(String status, int studentCount, OwnRank own, List<RankRow> topTen,
                                boolean answersReleased, String runId, String title, String courseCode,
                                String completedAt, List<TopicAccuracy> topics, List<LapAccuracy> laps) {
    }

    public record ReviewQuestion(String id, int lap, int number, String topic, String text, List<String> options,
                                 String answer, String correctAnswer, String explanation, Boolean correct) {
    }

    public record PlayEvent(String type, PlayState state) {
    }

    // ── run control (lecturer) ──

    public record UnlockRequest(@NotNull @Min(2) @Max(10) Integer lap) {
    }

    public record RunState(String runId, String status, int laps, int unlockedLap, String lapReleasedAt,
                           String endedAt, boolean answersReleased) {
    }

    public record RunLive(String runId, String status, int laps, int unlockedLap, String lapReleasedAt,
                          String endedAt, boolean answersReleased, String title, int playing,
                          int finishedCurrentLap, List<RankRow> topTen, List<LiveQuestion> questions,
                          List<CoachNote> coach) {
    }

    /** B59: how the class is answering one question of the open lap right now (counts only, never who). */
    public record LiveQuestion(String questionId, int lap, int position, String text, String correctOption, int served,
                               int answered, int timedOut, int correct, OptionCounts optionCounts, Integer avgTimeMs,
                               boolean closed) {
    }

    public record OptionCounts(int A, int B, int C, int D) {
    }

    /** B60: one AI coach note; {@code questionId} null for the end-of-quiz summary. */
    public record CoachNote(String questionId, String text, String createdAt) {
    }
}
