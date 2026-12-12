package com.quiz.push;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

/**
 * Sends the lecture summary when a lecture's check-in ends, whether the lecturer closed it or its window ran out:
 * every tick looks for check-ins that ended since the last tick. The mark starts when the app starts, so a check-in
 * that ended while the app was down gets no summary (one replica; a restart only skips those).
 */
@Component
class LectureSummaryWatch {

    private final PushRepository repo;
    private final PushNotifier notifier;
    private final Clock clock;
    private Instant mark;

    LectureSummaryWatch(PushRepository repo, PushNotifier notifier, Clock clock) {
        this.repo = repo;
        this.notifier = notifier;
        this.clock = clock;
        this.mark = clock.instant();
    }

    @Scheduled(fixedDelayString = "${app.push.summary-tick-ms:10000}",
            initialDelayString = "${app.push.summary-tick-ms:10000}")
    void tick() {
        scan(clock.instant());
    }

    /** Sends a summary for each check-in that ended after the mark and by {@code now}; returns how many. */
    synchronized int scan(Instant now) {
        if (!now.isAfter(mark)) {
            return 0;
        }
        int sent = 0;
        if (notifier.enabled()) {
            for (long lectureSessionId : repo.checkInsEnded(mark, now)) {
                notifier.lectureSummary(lectureSessionId);
                sent++;
            }
        }
        mark = now;
        return sent;
    }
}
