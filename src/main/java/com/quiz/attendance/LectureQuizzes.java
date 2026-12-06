package com.quiz.attendance;

import com.quiz.common.ApiException;

/**
 * What attendance needs from quizzes. B8 provides the real bean ({@code @Primary}); until then a lecture can't
 * have a quiz and there are no play streams.
 */
public interface LectureQuizzes {

    /**
     * The quiz a lecture will run: checks it belongs to the course and is ready. Throws the contract's errors. A quiz
     * of a course the caller can't manage is "not found", so its existence isn't revealed.
     */
    QuizRef prepare(long courseId, long quizId, boolean callerAdmin, long callerId);

    /** Creates the run for a just-opened lecture session, with lap 1 unlocked. Returns the run id. */
    long startRun(long lectureSessionId, QuizRef quiz);

    /** The quiz part of the live snapshot ({@code RunLive}), or null when the session has no quiz. */
    Object live(Long runId);

    /** Whether the run is over, so the lecture's live stream can end once check-in is also closed. */
    boolean ended(Long runId);

    /** Checks a student may read a run's play stream (checked in to its lecture session). */
    void checkPlayStream(long studentId, long runId);

    /** The quiz's title for the lecture session view, or null. */
    default String title(long quizId) {
        return null;
    }

    record QuizRef(long id, String title) {
    }

    /** Stand-in until B8. */
    LectureQuizzes NONE = new LectureQuizzes() {
        @Override
        public QuizRef prepare(long courseId, long quizId, boolean callerAdmin, long callerId) {
            throw ApiException.notFound("quiz_not_found", "No such quiz.");
        }

        @Override
        public long startRun(long lectureSessionId, QuizRef quiz) {
            throw new IllegalStateException("no quizzes before B8");
        }

        @Override
        public Object live(Long runId) {
            return null;
        }

        @Override
        public boolean ended(Long runId) {
            return true;
        }

        @Override
        public void checkPlayStream(long studentId, long runId) {
            throw ApiException.notFound("run_not_found", "No such quiz run.");
        }
    };
}
