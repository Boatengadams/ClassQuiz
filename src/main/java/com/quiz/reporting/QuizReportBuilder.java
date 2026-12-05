package com.quiz.reporting;

import com.quiz.reporting.ReportDtos.LapAccuracy;
import com.quiz.reporting.ReportDtos.OptionCounts;
import com.quiz.reporting.ReportDtos.QuestionReport;
import com.quiz.reporting.ReportDtos.ReportRankRow;
import com.quiz.reporting.ReportDtos.TopicAccuracy;
import com.quiz.reporting.ReportRepository.Participant;
import com.quiz.reporting.ReportRepository.QuestionInfo;
import com.quiz.reporting.ReportRepository.Served;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The quiz report's figures, from the questions each student was actually served (with randomise and "questions
 * per student", students see different questions). Accuracy is correct answers over served questions; a served
 * question with no answer counts as not correct. The ranking matches the live one: most correct, then least total
 * time, ties share a rank; it lists students with at least one answer.
 */
final class QuizReportBuilder {

    static final String NO_TOPIC = "No topic";

    private QuizReportBuilder() {
    }

    record Figures(int participants, double averageAccuracy, Integer averageTimeMs, List<ReportRankRow> ranking,
                   List<TopicAccuracy> topics, List<LapAccuracy> laps, List<QuestionReport> questions) {
    }

    static Figures build(List<Served> served, List<QuestionInfo> questions, List<Participant> participants) {
        Map<Long, QuestionInfo> byId = new HashMap<>();
        questions.forEach(q -> byId.put(q.id(), q));

        // per question
        List<QuestionReport> reports = new ArrayList<>();
        for (QuestionInfo q : questions) {
            int count = 0, answered = 0, timedOut = 0, correct = 0;
            int[] options = new int[4];
            long time = 0;
            for (Served s : served) {
                if (s.questionId() != q.id()) {
                    continue;
                }
                count++;
                if (s.answered() && s.chosen() == null) {
                    timedOut++;
                } else if (s.answered()) {
                    answered++;
                    time += s.timeMs();
                    options["ABCD".indexOf(s.chosen())]++;
                }
                if (s.correct()) {
                    correct++;
                }
            }
            reports.add(new QuestionReport(String.valueOf(q.id()), q.lap(), q.topic(), q.text(), q.correct(), count,
                    answered, timedOut, share(correct, count),
                    new OptionCounts(options[0], options[1], options[2], options[3]),
                    answered == 0 ? null : (int) Math.round((double) time / answered)));
        }

        // per topic and per lap, over served rows
        Map<String, int[]> topics = new LinkedHashMap<>();
        Map<Integer, int[]> laps = new java.util.TreeMap<>();
        int correctAll = 0;
        long answeredTime = 0;
        int answeredCount = 0;
        for (Served s : served) {
            QuestionInfo q = byId.get(s.questionId());
            String topic = q == null || q.topic() == null || q.topic().isBlank() ? NO_TOPIC : q.topic();
            int[] t = topics.computeIfAbsent(topic, k -> new int[2]);
            int[] l = laps.computeIfAbsent(s.lap(), k -> new int[2]);
            t[1]++;
            l[1]++;
            if (s.correct()) {
                t[0]++;
                l[0]++;
                correctAll++;
            }
            if (s.answered() && s.chosen() != null) {
                answeredTime += s.timeMs();
                answeredCount++;
            }
        }
        List<TopicAccuracy> topicList = topics.entrySet().stream()
                .map(e -> new TopicAccuracy(e.getKey(), share(e.getValue()[0], e.getValue()[1])))
                .sorted(Comparator.comparing(TopicAccuracy::topic, String.CASE_INSENSITIVE_ORDER)).toList();
        List<LapAccuracy> lapList = laps.entrySet().stream()
                .map(e -> new LapAccuracy(e.getKey(), share(e.getValue()[0], e.getValue()[1]))).toList();

        return new Figures(participants.size(), share(correctAll, served.size()),
                answeredCount == 0 ? null : (int) Math.round((double) answeredTime / answeredCount),
                ranking(served, participants), topicList, lapList, reports);
    }

    /** Every participant, ranked; {@code total} is the questions they were served. */
    static List<ReportRankRow> ranking(List<Served> served, List<Participant> participants) {
        record Score(Participant p, int correct, int total, long time) {
        }
        List<Score> scores = new ArrayList<>();
        for (Participant p : participants) {
            int correct = 0, total = 0;
            long time = 0;
            for (Served s : served) {
                if (s.studentId() != p.studentId()) {
                    continue;
                }
                total++;
                if (s.correct()) {
                    correct++;
                }
                if (s.answered()) {
                    time += s.timeMs();
                }
            }
            scores.add(new Score(p, correct, total, time));
        }
        scores.sort(Comparator.comparingInt(Score::correct).reversed().thenComparingLong(Score::time)
                .thenComparingLong(s -> s.p().studentId()));
        List<ReportRankRow> rows = new ArrayList<>();
        for (int i = 0; i < scores.size(); i++) {
            Score s = scores.get(i);
            int rank = i + 1;
            if (i > 0) {
                Score prev = scores.get(i - 1);
                if (prev.correct() == s.correct() && prev.time() == s.time()) {
                    rank = rows.get(i - 1).rank();
                }
            }
            String name = s.p().name() != null ? s.p().name() : s.p().indexNumber();
            rows.add(new ReportRankRow(rank, name, s.correct(), s.total(), s.time(), false, s.p().indexNumber()));
        }
        return rows;
    }

    /** {@code part / whole} rounded to 4 places; 0 when nothing was served. */
    static double share(int part, int whole) {
        return whole == 0 ? 0 : BigDecimal.valueOf(part).divide(BigDecimal.valueOf(whole), 4, RoundingMode.HALF_UP)
                .doubleValue();
    }
}
