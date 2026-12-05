package com.quiz.reporting;

import java.util.List;

/** Response records of the report routes (api/openapi.yaml, tag "Reports"). */
final class ReportDtos {

    private ReportDtos() {
    }

    /** A ranking row for staff: the full register name (the index number if the row was removed). */
    record ReportRankRow(int rank, String displayName, int correct, int total, long totalTimeMs, boolean own,
                         String indexNumber) {
    }

    record TopicAccuracy(String topic, double accuracy) {
    }

    record LapAccuracy(int lap, double accuracy) {
    }

    record OptionCounts(int A, int B, int C, int D) {
    }

    record QuestionReport(String questionId, int lap, String topic, String text, String correct, int served,
                          int answered, int timedOut, double correctShare, OptionCounts optionCounts,
                          Integer avgTimeMs) {
    }

    record QuizReport(String runId, String lectureSessionId, String title, String courseCode, String status,
                      String startedAt, String endedAt, int checkedIn, int participants, double averageAccuracy,
                      Integer averageTimeMs, List<ReportRankRow> ranking, List<TopicAccuracy> topics,
                      List<LapAccuracy> laps, List<QuestionReport> questions) {
    }
}
