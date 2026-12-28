package com.quiz.quiz;

import com.quiz.attendance.CheckInService;
import com.quiz.attendance.LectureSessionRepository.SessionRow;
import com.quiz.attendance.StreamTickets;
import com.quiz.quiz.QuizDtos.LapBundles;
import com.quiz.quiz.QuizDtos.LapKey;
import com.quiz.common.ApiException;
import com.quiz.quiz.QuizDtos.AnswerAck;
import com.quiz.quiz.QuizDtos.PlayState;
import com.quiz.quiz.QuizDtos.RankingSnapshot;
import com.quiz.quiz.QuizDtos.ReviewQuestion;
import com.quiz.quiz.QuizDtos.RunState;
import com.quiz.quiz.QuizDtos.ServedLap;
import com.quiz.quiz.QuizDtos.StudentResult;
import com.quiz.quiz.QuizDtos.SubmitAnswersRequest;
import com.quiz.quiz.QuizDtos.UnlockRequest;
import com.quiz.quiz.RunRepository.Run;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/** Quiz play (students), quiz control (lecturers) and the student event stream (api/openapi.yaml). */
@RestController
public class PlayController {

    private final PlayService play;
    private final RunControlService control;
    private final PlayEvents events;
    private final StreamTickets tickets;
    private final RunRepository runs;

    private final CheckInService checkIns;

    public PlayController(PlayService play, RunControlService control, PlayEvents events, StreamTickets tickets,
                          RunRepository runs, CheckInService checkIns) {
        this.play = play;
        this.control = control;
        this.events = events;
        this.tickets = tickets;
        this.runs = runs;
        this.checkIns = checkIns;
    }

    /**
     * B57: the lecture's quiz, locked lap by lap, after a correct code: the room lookup's checks (never an attempt),
     * then a 404 {@code no_quiz} when the lecture has none.
     */
    @GetMapping("/checkin/bundles")
    @PreAuthorize("hasRole('STUDENT')")
    public LapBundles bundles(@RequestParam(required = false) String code, @AuthenticationPrincipal Jwt jwt) {
        SessionRow session = checkIns.bundleSession(jwt, code);
        if (session.runId() == null) {
            throw ApiException.notFound("no_quiz", "This lecture has no quiz.");
        }
        return play.bundles(session.runId(), Me.of(jwt).id());
    }

    /** B57: the key that opens one locked lap, only when checked in and the lap is open (starts the lap's time). */
    @GetMapping("/quiz-runs/{runId}/laps/{lap}/key")
    @PreAuthorize("hasRole('STUDENT')")
    public LapKey lapKey(@PathVariable String runId, @PathVariable int lap, @AuthenticationPrincipal Jwt jwt) {
        return play.lapKey(Me.of(jwt), runId, lap);
    }

    @GetMapping("/play/current")
    @PreAuthorize("hasRole('STUDENT')")
    public PlayState current(@AuthenticationPrincipal Jwt jwt) {
        return play.current(Me.of(jwt));
    }

    @GetMapping("/quiz-runs/{runId}/state")
    @PreAuthorize("hasRole('STUDENT')")
    public PlayState state(@PathVariable String runId, @AuthenticationPrincipal Jwt jwt) {
        return play.state(Me.of(jwt), runId);
    }

    @GetMapping("/quiz-runs/{runId}/laps/{lap}")
    @PreAuthorize("hasRole('STUDENT')")
    public ServedLap lap(@PathVariable String runId, @PathVariable int lap, @AuthenticationPrincipal Jwt jwt) {
        return play.lap(Me.of(jwt), runId, lap);
    }

    @PostMapping("/quiz-runs/{runId}/answers")
    @PreAuthorize("hasRole('STUDENT')")
    public AnswerAck answers(@PathVariable String runId, @Valid @RequestBody SubmitAnswersRequest body,
                             @AuthenticationPrincipal Jwt jwt) {
        return play.answer(Me.of(jwt), runId, body);
    }

    @GetMapping("/quiz-runs/{runId}/ranking")
    @PreAuthorize("hasRole('STUDENT')")
    public RankingSnapshot ranking(@PathVariable String runId, @AuthenticationPrincipal Jwt jwt) {
        return play.ranking(Me.of(jwt), runId);
    }

    @GetMapping("/quiz-runs/{runId}/result")
    @PreAuthorize("hasRole('STUDENT')")
    public StudentResult result(@PathVariable String runId, @AuthenticationPrincipal Jwt jwt) {
        return play.result(Me.of(jwt), runId);
    }

    @GetMapping("/quiz-runs/{runId}/review")
    @PreAuthorize("hasRole('STUDENT')")
    public List<ReviewQuestion> review(@PathVariable String runId, @AuthenticationPrincipal Jwt jwt) {
        return play.review(Me.of(jwt), runId);
    }

    /** Ticket only (no bearer): see attendance StreamSecurity. */
    @GetMapping(path = "/quiz-runs/{runId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable String runId, @RequestParam(required = false) String ticket) {
        StreamTickets.Ticket t = tickets.redeem(ticket, "play");
        long id = Me.parse(runId, "run_not_found", "No such quiz run.");
        Run run = runs.find(id).orElseThrow(PlayService::runNotFound);
        if (!t.ownerIsStudent() || t.id() != id || !runs.checkedIn(id, t.ownerId())) {
            throw ApiException.forbidden("forbidden", "This ticket can't open this quiz's events.");
        }
        return events.watch(run, t.ownerId());
    }

    @PostMapping("/quiz-runs/{runId}/unlock")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public RunState unlock(@PathVariable String runId, @Valid @RequestBody UnlockRequest body,
                           @AuthenticationPrincipal Jwt jwt) {
        return control.unlock(Me.of(jwt), runId, body.lap());
    }

    /** B56: starts the quiz for everyone at once (opens lap 1). */
    @PostMapping("/quiz-runs/{runId}/start")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public RunState start(@PathVariable String runId, @AuthenticationPrincipal Jwt jwt) {
        return control.start(Me.of(jwt), runId);
    }

    @PostMapping("/quiz-runs/{runId}/end")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public RunState end(@PathVariable String runId, @AuthenticationPrincipal Jwt jwt) {
        return control.end(Me.of(jwt), runId);
    }

    @PostMapping("/quiz-runs/{runId}/release-answers")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public RunState releaseAnswers(@PathVariable String runId, @AuthenticationPrincipal Jwt jwt) {
        return control.releaseAnswers(Me.of(jwt), runId);
    }
}
