package com.quiz.analytics;

import java.util.Set;

/** B41: the only event names that are stored (api/openapi.yaml AnalyticsEventName). Others are dropped. */
final class EventNames {

    static final Set<String> ALLOWED = Set.of(
            "app.open",
            "student.google_start", "student.linked", "student.passkey_added", "student.checkin_ok",
            "student.checkin_refused", "quiz.lap_loaded", "quiz.results_seen",
            "lecturer.lecture_opened", "lecturer.lap_unlocked", "lecturer.run_ended", "lecturer.answers_released",
            "api.error", "screen.error", "stream.reconnect", "push.opt_in", "push.opt_out",
            "vitals.lcp", "vitals.inp", "vitals.cls", "screen.view", "ui.click");

    static final String VIEW = "screen.view";
    static final String CLICK = "ui.click";

    /** B54: the only screens a view may name (AnalyticsScreenName), so nobody can store a made-up one. */
    static final Set<String> SCREENS = Set.of(
            "check-in", "checked-in", "quiz/question", "quiz/ranking", "quiz/waiting", "quiz/results",
            "quiz/review", "profile", "my-quizzes", "lecturer/quizzes", "lecturer/quizzes/id", "lecturer/sessions",
            "lecturer/reports", "lecturer/courses", "lecturer/courses/id", "lecturer/classes",
            "lecturer/classes/id", "lecturer/assistants", "admin/venues", "admin/invites", "admin/courses",
            "admin/courses/id", "admin/students", "admin/students/id", "admin/lectures", "admin/lecturers",
            "admin/assistants", "admin/classes", "admin/classes/id", "admin/health");

    /** B54: the only buttons a click may name (AnalyticsClickName). Never anything typed, chosen or marked. */
    static final Set<String> CLICKS = Set.of(
            "checkin.submit", "tab.join", "tab.quizzes", "tab.profile", "quiz.review",
            "install.open", "push.allow", "profile.signout",
            "lecture.open", "lap.unlock", "run.end", "answers.release", "quiz.create", "quiz.ai_generate",
            "register.import", "report.export", "attendance.manual",
            "student.add", "lecturer.invite", "venue.save", "course.create");

    private EventNames() {
    }
}
