package com.quiz;

import java.util.List;

public final class Dto {
    private Dto() {}

    public record JoinRequest(String indexNumber, String name, String deviceId) {}
    public record UnlockRequest(String code) {}
    public record CreateSessionRequest(long quizId, int laps) {}
    /** option is null when the question timed out. */
    public record AnswerItem(long questionId, String option, int timeMs) {}
    public record AnswerBatch(List<AnswerItem> answers) {}
    public record RankRow(int rank, String name, int correct, long totalTimeMs) {}
    public record KeyResponse(int lap, String key) {}
}
