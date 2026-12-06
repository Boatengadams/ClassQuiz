package com.quiz.quiz;

import com.quiz.attendance.LectureQuizzes;
import com.quiz.common.ApiException;
import com.quiz.course.CourseAccess;
import com.quiz.quiz.QuizDtos.LapSummary;
import com.quiz.quiz.RunRepository.Run;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;

/** What attendance needs from quizzes (replaces the B7 stand-in). */
@Component
@Primary
public class QuizLectureHooks implements LectureQuizzes {

    private final QuizRepository quizzes;
    private final CourseAccess access;
    private final RunRepository runs;
    private final RunControlService control;
    private final Clock clock;

    public QuizLectureHooks(QuizRepository quizzes, RunRepository runs, RunControlService control, Clock clock,
                            CourseAccess access) {
        this.quizzes = quizzes;
        this.access = access;
        this.runs = runs;
        this.control = control;
        this.clock = clock;
    }

    @Override
    public QuizRef prepare(long courseId, long quizId, boolean callerAdmin, long callerId) {
        QuizRepository.QuizOwner quiz = quizzes.owner(quizId).orElseThrow(QuizService::notFound);
        if (quiz.courseId() != courseId) {
            // The caller can manage the quiz's course: say it's the wrong course. Else give no hint it exists.
            if (!access.canManage(callerAdmin, callerId, quiz.courseId())) {
                throw QuizService.notFound();
            }
            throw ApiException.badRequest("quiz_course_mismatch", "This quiz belongs to another course.");
        }
        List<LapSummary> laps = quizzes.laps(quizId);
        boolean ready = "ready".equals(quiz.status()) && !laps.isEmpty() && laps.stream().allMatch(l ->
                l.approvedCount() > 0 && (l.questionsPerStudent() == null || l.questionsPerStudent() <= l.approvedCount()));
        if (!ready) {
            throw ApiException.conflict("quiz_not_ready", "This quiz isn't ready: set it to ready and make sure every "
                    + "lap has enough approved questions.");
        }
        return new QuizRef(quizId, quizzes.title(quizId).orElse(""));
    }

    @Override
    public long startRun(long lectureSessionId, QuizRef quiz) {
        return runs.insert(quiz.id(), lectureSessionId, quizzes.laps(quiz.id()).size(), clock.instant());
    }

    @Override
    public Object live(Long runId) {
        return runId == null ? null : control.live(runId);
    }

    @Override
    public boolean ended(Long runId) {
        return runId == null || runs.find(runId).map(Run::ended).orElse(true);
    }

    @Override
    public void checkPlayStream(long studentId, long runId) {
        runs.find(runId).orElseThrow(PlayService::runNotFound);
        if (!runs.checkedIn(runId, studentId)) {
            throw ApiException.forbidden("not_checked_in", "Check in to this lecture to play its quiz.");
        }
    }

    @Override
    public String title(long quizId) {
        return quizzes.title(quizId).orElse(null);
    }
}
