package com.quiz.quiz;

import com.quiz.course.CourseAccess;
import com.quiz.push.PushNotifier;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.quiz.QuizDtos.RunLive;
import com.quiz.quiz.QuizDtos.RunState;
import com.quiz.quiz.RunRepository.Run;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.Map;

/** The lecturer side of a run: unlock the next lap, end, release answers; and the live summary. */
@Service
public class RunControlService {

    private final RunRepository runs;
    private final RankingService ranking;
    private final PlayEvents events;
    private final AuditService audit;
    private final Clock clock;
    private final CourseAccess access;
    private final PushNotifier push;

    public RunControlService(RunRepository runs, RankingService ranking, PlayEvents events, AuditService audit,
                             Clock clock, CourseAccess access, PushNotifier push) {
        this.access = access;
        this.push = push;
        this.runs = runs;
        this.ranking = ranking;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    /** The run if the caller is its course's lecturer or an admin; else 404. */
    Run managed(Me me, String runId) {
        long id = Me.parse(runId, "run_not_found", "No such quiz run.");
        Run run = runs.find(id).orElseThrow(PlayService::runNotFound);
        if (!me.manages(access, run.courseId())) {
            throw PlayService.runNotFound();
        }
        return run;
    }

    public RunState unlock(Me me, String runId, int lap) {
        Run run = managed(me, runId);
        if (run.ended()) {
            throw ApiException.conflict("run_ended", "This quiz has ended.");
        }
        if (lap != run.unlockedLap() + 1 || lap > run.laps()) {
            throw ApiException.badRequest("invalid_lap", "The next lap to unlock is "
                    + (run.unlockedLap() + 1) + " (of " + run.laps() + ").");
        }
        if (!runs.unlock(run.id(), lap, clock.instant())) {
            throw ApiException.conflict("run_ended", "The quiz changed meanwhile. Reload it.");
        }
        ranking.changed(run.id());
        audit.record(actor(me), "quiz_run.unlock", "quiz_run:" + run.id(), null, Map.of("lap", lap));
        events.publish(run.id(), "lap_unlocked");
        push.lapOpened(run.id(), lap);
        return state(run.id());
    }

    /**
     * B56: starts the quiz for everyone at once: opens lap 1 with the same guarded update as an unlock (so it never
     * happens twice), sends {@code lap_unlocked}, audited as {@code quiz_run.start}.
     */
    public RunState start(Me me, String runId) {
        Run run = managed(me, runId);
        if (run.ended()) {
            throw ApiException.conflict("run_ended", "This quiz has ended.");
        }
        if (run.unlockedLap() > 0 || !runs.unlock(run.id(), 1, clock.instant())) {
            throw ApiException.conflict("already_started", "This quiz has already started.");
        }
        ranking.changed(run.id());
        audit.record(actor(me), "quiz_run.start", "quiz_run:" + run.id(), null, Map.of());
        events.publish(run.id(), "lap_unlocked");
        push.lapOpened(run.id(), 1);
        return state(run.id());
    }

    public RunState end(Me me, String runId) {
        Run run = managed(me, runId);
        if (!run.ended()) {
            runs.end(run.id(), clock.instant());
            audit.record(actor(me), "quiz_run.end", "quiz_run:" + run.id(), null, Map.of());
            events.publish(run.id(), "run_ended");
            push.resultsReady(run.id());
        }
        return state(run.id());
    }

    /**
     * B21: the autopilot opens the next lap, with the same guarded update, events and ranking refresh as the
     * lecturer's unlock; audited as SYSTEM. False when the lap was opened meanwhile or the run ended.
     */
    boolean autoUnlock(long runId, int lap) {
        if (!runs.unlock(runId, lap, clock.instant())) {
            return false;
        }
        ranking.changed(runId);
        audit.record(Actor.SYSTEM, "quiz_run.auto_unlock", "quiz_run:" + runId, null, Map.of("lap", lap));
        events.publish(runId, "lap_unlocked");
        push.lapOpened(runId, lap);
        return true;
    }

    /** B21: the autopilot ends the run ({@code reason}: last_lap or idle). False when it had already ended. */
    boolean autoEnd(long runId, String reason) {
        if (!runs.end(runId, clock.instant())) {
            return false;
        }
        audit.record(Actor.SYSTEM, "quiz_run.auto_end", "quiz_run:" + runId, null, Map.of("reason", reason));
        events.publish(runId, "run_ended");
        push.resultsReady(runId);
        return true;
    }

    public RunState releaseAnswers(Me me, String runId) {
        Run run = managed(me, runId);
        if (!run.ended()) {
            throw ApiException.conflict("run_not_ended", "End the quiz before releasing the answers.");
        }
        if (!run.answersReleased()) {
            runs.releaseAnswers(run.id());
            audit.record(actor(me), "quiz_run.release_answers", "quiz_run:" + run.id(), null, Map.of());
            events.publish(run.id(), "answers_released");
            push.resultsReady(run.id());
        }
        return state(run.id());
    }

    RunState state(long runId) {
        return toState(runs.find(runId).orElseThrow(PlayService::runNotFound));
    }

    static RunState toState(Run run) {
        return new RunState(String.valueOf(run.id()), run.ended() ? "ended" : "live", run.laps(), run.unlockedLap(),
                run.lapReleasedAt().toString(), run.endedAt() == null ? null : run.endedAt().toString(),
                run.answersReleased());
    }

    /** The live summary for the lecture's stream (B59 questions, B60 coach notes). Public for tests. */
    public RunLive live(long runId) {
        Run run = runs.find(runId).orElse(null);
        if (run == null) {
            return null;
        }
        RunState s = toState(run);
        // B59: the open lap's live counts (none before the start); B60: the coach's notes
        List<QuizDtos.LiveQuestion> questions = run.unlockedLap() == 0 ? List.of()
                : runs.liveQuestions(run.id(), run.quizId(), run.unlockedLap(), run.ended());
        return new RunLive(s.runId(), s.status(), s.laps(), s.unlockedLap(), s.lapReleasedAt(), s.endedAt(),
                s.answersReleased(), run.title(), runs.playing(run.id()), runs.finishedLap(run.id(), run.unlockedLap()),
                ranking.topTenForStaff(run), questions, runs.coachNotes(run.id()));
    }

    private static Actor actor(Me me) {
        return new Actor("LECTURER", String.valueOf(me.id()));
    }
}
