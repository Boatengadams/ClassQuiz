package com.quiz.quiz;

import com.quiz.course.CourseAccess;

import com.quiz.common.ApiException;
import com.quiz.quiz.QuizDtos.ApproveRequest;
import com.quiz.quiz.QuizDtos.LapSetting;
import com.quiz.quiz.QuizDtos.QuestionInput;
import com.quiz.quiz.QuizDtos.Quiz;
import com.quiz.quiz.QuizDtos.QuizInput;
import com.quiz.quiz.QuizDtos.QuizSummary;
import com.quiz.quiz.QuizRepository.QuizOwner;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Quizzes of a course: create, read, replace, delete and approve questions. */
@Service
public class QuizService {

    private final QuizRepository quizzes;
    private final CourseAccess access;

    public QuizService(QuizRepository quizzes, CourseAccess access) {
        this.quizzes = quizzes;
        this.access = access;
    }

    public List<QuizSummary> list(Me me, String courseId) {
        Long course = courseId == null || courseId.isBlank() ? null
                : Me.parse(courseId, "course_not_found", "No such course.");
        return quizzes.list(me.admin() ? null : me.id(), course);
    }

    public Quiz get(Me me, String quizId) {
        return quizzes.quiz(owned(me, quizId).quizId()).orElseThrow(QuizService::notFound);
    }

    @Transactional
    public Quiz create(Me me, QuizInput in) {
        long courseId = ownCourse(me, in.courseId());
        checkLaps(in);
        long id = quizzes.insertQuiz(courseId, Text.line(in.title()), in.status(), in.randomise(),
                in.instantFeedbackOn(), in.defaultSeconds());
        quizzes.setLapMode(id, in.lapModeOrAuto());
        quizzes.setAiCoach(id, in.aiCoachOrOff());
        quizzes.replaceLaps(id, sortedLaps(in));
        writeQuestions(id, in.questions(), Map.of(), !me.admin() && quizzes.isAssistant(me.id()));
        return quizzes.quiz(id).orElseThrow();
    }

    @Transactional
    public Quiz update(Me me, String quizId, QuizInput in) {
        if (in.version() == null) {
            throw ApiException.badRequest("validation_failed", "version is required.");
        }
        QuizOwner owner = owned(me, quizId);
        long courseId = ownCourse(me, in.courseId());
        checkLaps(in);
        if (quizzes.hasLiveRun(owner.quizId())) {
            throw ApiException.conflict("quiz_in_use", "This quiz is being played. End the quiz first.");
        }
        Map<Long, Boolean> existing = quizzes.liveQuestionIds(owner.quizId());
        Set<Long> kept = new HashSet<>();
        List<Long> unknown = new ArrayList<>();
        for (QuestionInput q : in.questions()) {
            if (q.id() == null || q.id().isBlank()) {
                continue;
            }
            Long id = parseOrNull(q.id());
            if (id == null || !existing.containsKey(id) || !kept.add(id)) {
                unknown.add(id);
            }
        }
        if (!unknown.isEmpty()) {
            throw ApiException.badRequest("question_not_in_quiz", "A question doesn't belong to this quiz.");
        }
        if (!quizzes.updateQuiz(owner.quizId(), in.version(), courseId, Text.line(in.title()), in.status(),
                in.randomise(), in.instantFeedbackOn(), in.defaultSeconds())) {
            throw ApiException.conflict("quiz_edit_conflict", "Someone changed this quiz. Reload it and try again.");
        }
        quizzes.setLapMode(owner.quizId(), in.lapModeOrAuto());
        quizzes.setAiCoach(owner.quizId(), in.aiCoachOrOff());
        quizzes.replaceLaps(owner.quizId(), sortedLaps(in));
        List<Long> removed = existing.keySet().stream().filter(id -> !kept.contains(id)).toList();
        quizzes.hideQuestions(removed);
        quizzes.parkPositions(owner.quizId());
        writeQuestions(owner.quizId(), in.questions(), existing, !me.admin() && quizzes.isAssistant(me.id()));
        return quizzes.quiz(owner.quizId()).orElseThrow();
    }

    @Transactional
    public void delete(Me me, String quizId) {
        QuizOwner owner = owned(me, quizId);
        if (quizzes.hasRuns(owner.quizId())) {
            throw ApiException.conflict("quiz_in_use", "This quiz has been played, so its reports keep it.");
        }
        quizzes.delete(owner.quizId());
    }

    @Transactional
    public Quiz approve(Me me, String quizId, ApproveRequest req) {
        QuizOwner owner = owned(me, quizId);
        Map<Long, Boolean> existing = quizzes.liveQuestionIds(owner.quizId());
        List<Long> ids = new ArrayList<>();
        for (String raw : new LinkedHashSet<>(req.questionIds())) {
            Long id = parseOrNull(raw);
            if (id == null || !existing.containsKey(id)) {
                throw ApiException.badRequest("question_not_in_quiz", "A question doesn't belong to this quiz.");
            }
            ids.add(id);
        }
        // B65: only the lecturer (or an admin) approves what students are served; a TA's questions wait for them
        if (!me.admin() && quizzes.isAssistant(me.id())) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "ai_needs_lecturer",
                    "Your lecturer approves questions before students get them.");
        }
        quizzes.approve(owner.quizId(), ids);
        quizzes.touch(owner.quizId());
        return quizzes.quiz(owner.quizId()).orElseThrow();
    }

    /** Writes the questions in array order: position counts up within each lap. */
    /**
     * B65: {@code byAssistant} saves a TA's new questions as drafts and never approves an edited one, so only the
     * lecturer (or an admin) approves what students are served.
     */
    private void writeQuestions(long quizId, List<QuestionInput> questions, Map<Long, Boolean> existing,
                                boolean byAssistant) {
        Map<Integer, Integer> positions = new HashMap<>();
        for (QuestionInput q : questions) {
            int position = positions.merge(q.lap(), 1, Integer::sum);
            List<String> options = q.options().stream().map(Text::line).toList();
            String text = Text.block(q.text());
            if (text.isEmpty() || options.stream().anyMatch(String::isEmpty)) {
                // only markup (e.g. a <script>), which the sanitizer removes
                throw ApiException.badRequest("validation_failed",
                        "A question or option is empty once HTML is removed. Write it as plain text.");
            }
            String topic = Text.lineOrNull(q.topic());
            String explanation = Text.blockOrNull(q.explanation());
            Long id = q.id() == null || q.id().isBlank() ? null : parseOrNull(q.id());
            if (id == null) {
                quizzes.insertQuestion(quizId, q.lap(), position, topic, text, options, q.correct(),
                        explanation, q.seconds(), !byAssistant);
            } else {
                boolean handEntered = !existing.get(id);
                quizzes.updateQuestion(id, q.lap(), position, topic, text, options, q.correct(),
                        explanation, q.seconds(), handEntered && !byAssistant);
            }
        }
    }

    /** Laps are 1..n with no gaps or repeats; every question is in one of them; x is only set where there are questions. */
    private static void checkLaps(QuizInput in) {
        List<LapSetting> laps = sortedLaps(in);
        for (int i = 0; i < laps.size(); i++) {
            if (laps.get(i).lap() != i + 1) {
                throw invalidLaps("Laps are numbered 1, 2, 3 … with no gaps or repeats.");
            }
        }
        Map<Integer, Integer> counts = new HashMap<>();
        for (QuestionInput q : in.questions()) {
            if (q.lap() > laps.size()) {
                throw invalidLaps("A question is in lap " + q.lap() + ", but the quiz has " + laps.size() + " laps.");
            }
            counts.merge(q.lap(), 1, Integer::sum);
        }
        for (LapSetting lap : laps) {
            Integer x = lap.questionsPerStudent();
            int n = counts.getOrDefault(lap.lap(), 0);
            if (x != null && (n == 0 || x > n)) {
                throw invalidLaps("Lap " + lap.lap() + " gives each student " + x + " questions but has " + n + ".");
            }
        }
    }

    private static List<LapSetting> sortedLaps(QuizInput in) {
        return in.laps().stream().sorted((a, b) -> Integer.compare(a.lap(), b.lap())).toList();
    }

    private static ApiException invalidLaps(String message) {
        return ApiException.badRequest("invalid_lap_settings", message);
    }

    /** The quiz if the caller manages its course; else 404 (no hint that it exists). */
    QuizOwner owned(Me me, String quizId) {
        long id = Me.parse(quizId, "quiz_not_found", "No such quiz.");
        QuizOwner owner = quizzes.owner(id).orElseThrow(QuizService::notFound);
        if (!me.manages(access, owner.courseId())) {
            throw notFound();
        }
        return owner;
    }

    private long ownCourse(Me me, String courseId) {
        long id = Me.parse(courseId, "course_not_found", "No such course.");
        if (!quizzes.courseExists(id) || !me.manages(access, id)) {
            throw ApiException.notFound("course_not_found", "No such course.");
        }
        return id;
    }

    private static Long parseOrNull(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static ApiException notFound() {
        return ApiException.notFound("quiz_not_found", "No such quiz.");
    }
}
