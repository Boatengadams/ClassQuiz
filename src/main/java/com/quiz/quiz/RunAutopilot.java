package com.quiz.quiz;

import com.quiz.quiz.RunRepository.Due;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * B21: laps open and quizzes end on their own, so no student is left waiting for a lecturer who has moved on.
 *
 * <p>While the lecture's check-in is open nothing happens (late students still have lap 1 to play). Once it has
 * closed, the next lap opens when every checked-in student has finished the current one, or at the latest
 * {@code app.quiz.lap-grace} after the lap's question time, counted from when the lap opened or from when check-in
 * closed, whichever is later. After the last lap the quiz ends by the same rule. A quiz with nothing happening for
 * {@code app.quiz.idle-end} after check-in closed also ends. Every step goes through {@link RunControlService}, so it
 * sends the same events as the lecturer's buttons, is audited as SYSTEM and never races them.
 */
@Component
public class RunAutopilot {

    private static final Logger log = LoggerFactory.getLogger(RunAutopilot.class);

    /** What to do with a run now. */
    enum Step { NONE, UNLOCK, END_LAST_LAP, END_IDLE }

    private final RunRepository runs;
    private final RunControlService control;
    private final Clock clock;
    private final Duration lapGrace;
    private final Duration idleEnd;

    public RunAutopilot(RunRepository runs, RunControlService control, Clock clock,
                        @Value("${app.quiz.lap-grace:1m}") Duration lapGrace,
                        @Value("${app.quiz.idle-end:30m}") Duration idleEnd) {
        this.runs = runs;
        this.control = control;
        this.clock = clock;
        this.lapGrace = lapGrace;
        this.idleEnd = idleEnd;
    }

    @Scheduled(fixedDelayString = "${app.quiz.autopilot-tick-ms:5000}",
            initialDelayString = "${app.quiz.autopilot-tick-ms:5000}")
    void tick() {
        run(clock.instant());
    }

    private com.quiz.common.AppSettings settings;

    /** B63: the admin's lap grace and idle end (the configured values are their defaults). */
    @org.springframework.beans.factory.annotation.Autowired
    void setSettings(com.quiz.common.AppSettings settings) {
        this.settings = settings;
    }

    /** Checks every live run as of {@code now}; returns how many steps were taken. */
    int run(Instant now) {
        int steps = 0;
        for (Due due : runs.liveForAutopilot()) {
            try {
                Duration grace = settings == null ? lapGrace
                        : Duration.ofSeconds(settings.get(com.quiz.common.AppSettings.Setting.QUIZ_LAP_GRACE_S));
                Duration idle = settings == null ? idleEnd
                        : Duration.ofMinutes(settings.get(com.quiz.common.AppSettings.Setting.QUIZ_IDLE_END_MIN));
                boolean done = switch (decide(due, now, grace, idle)) {
                    case UNLOCK -> control.autoUnlock(due.id(), due.unlockedLap() + 1);
                    case END_LAST_LAP -> control.autoEnd(due.id(), "last_lap");
                    case END_IDLE -> control.autoEnd(due.id(), "idle");
                    case NONE -> false;
                };
                if (done) {
                    steps++;
                }
            } catch (RuntimeException e) {
                // one bad run must not stop the others
                log.warn("autopilot step failed for quiz run {}", due.id(), e);
            }
        }
        return steps;
    }

    /** The rule, without the database: see the class comment. */
    static Step decide(Due due, Instant now, Duration lapGrace, Duration idleEnd) {
        if (now.isBefore(due.checkInEnd())) {
            return Step.NONE;   // check-in still open
        }
        if (due.unlockedLap() == 0) {
            // B56: only the lecturer starts a quiz; one never started ends once idle after check-in closed
            return now.isBefore(due.checkInEnd().plus(idleEnd)) ? Step.NONE : Step.END_IDLE;
        }
        Instant start = later(due.lapReleasedAt(), due.checkInEnd());
        boolean timeUp = !now.isBefore(start.plusSeconds(due.lapSeconds()).plus(lapGrace));
        boolean allDone = due.present() > 0 && due.finished() >= due.present();
        if (timeUp || allDone) {
            if (due.unlockedLap() < due.laps()) {
                // B56: with the quiz's lapMode 'lecturer' only the lecturer opens laps (idle end still applies)
                if (!due.lecturerLaps()) {
                    return Step.UNLOCK;
                }
            } else {
                return Step.END_LAST_LAP;
            }
        }
        Instant lastActivity = due.lastAnswer() == null ? start : later(start, due.lastAnswer());
        return now.isBefore(lastActivity.plus(idleEnd)) ? Step.NONE : Step.END_IDLE;
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }
}
