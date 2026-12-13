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
            "vitals.lcp", "vitals.inp", "vitals.cls");

    private EventNames() {
    }
}
