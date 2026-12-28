package com.quiz.quiz;

import com.quiz.common.ApiException;
import com.quiz.common.RateLimiter;
import com.quiz.common.RateLimiter.Limit;
import com.quiz.quiz.QuizDtos.AnswerAck;
import com.quiz.quiz.QuizDtos.AnswerItem;
import com.quiz.quiz.QuizDtos.AnswerResult;
import com.quiz.quiz.QuizDtos.LapAccuracy;
import com.quiz.quiz.QuizDtos.PlayState;
import com.quiz.quiz.QuizDtos.RankingSnapshot;
import com.quiz.quiz.QuizDtos.ReviewQuestion;
import com.quiz.quiz.QuizDtos.ServedLap;
import com.quiz.quiz.QuizDtos.ServedQuestion;
import com.quiz.quiz.QuizDtos.StudentResult;
import com.quiz.quiz.QuizDtos.SubmitAnswersRequest;
import com.quiz.quiz.QuizDtos.TopicAccuracy;
import com.quiz.quiz.RunRepository.Mark;
import com.quiz.quiz.RunRepository.Run;
import com.quiz.quiz.RunRepository.Scored;
import com.quiz.quiz.RunRepository.Target;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** The student side of a quiz run. Only students checked in to the run's lecture session may play. */
@Service
public class PlayService {

    static final Duration CURRENT_WINDOW = Duration.ofHours(12);
    static final int MIN_CREDIT_MS = 300;
    /** B51: extra time per answer for a slow connection, on top of the question times before it. */
    static final Duration LATE_ALLOWANCE = Duration.ofSeconds(10);
    static final Limit ANSWERS = new Limit("answers", 120, Duration.ofMinutes(1));

    private final RunRepository runs;
    private final RankingService ranking;
    private final RateLimiter limiter;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final LapKeys keys;

    public PlayService(RunRepository runs, RankingService ranking, RateLimiter limiter, Clock clock,
                       TransactionTemplate tx, LapKeys keys) {
        this.keys = keys;
        this.tx = tx;
        this.runs = runs;
        this.ranking = ranking;
        this.limiter = limiter;
        this.clock = clock;
    }

    /** The run if it exists (404) and the student is checked in to its lecture session (403). */
    Run playable(Me me, String runId) {
        long id = Me.parse(runId, "run_not_found", "No such quiz run.");
        Run run = runs.find(id).orElseThrow(PlayService::runNotFound);
        if (!me.student() || !runs.checkedIn(run.id(), me.id())) {
            throw ApiException.forbidden("not_checked_in", "Check in to this lecture to play its quiz.");
        }
        return run;
    }

    public PlayState current(Me me) {
        if (!me.student()) {
            throw ApiException.forbidden("forbidden", "Only students play quizzes.");
        }
        long runId = runs.currentRun(me.id(), clock.instant().minus(CURRENT_WINDOW))
                .orElseThrow(() -> ApiException.notFound("no_active_quiz", "There is no quiz for you right now."));
        return state(runs.find(runId).orElseThrow(PlayService::runNotFound), me.id());
    }

    public PlayState state(Me me, String runId) {
        return state(playable(me, runId), me.id());
    }

    PlayState state(Run run, long studentId) {
        return new PlayState(String.valueOf(run.id()), String.valueOf(run.lectureSessionId()), run.title(),
                run.courseCode(), run.ended() ? "ended" : "live", run.laps(), run.unlockedLap(),
                run.lapReleasedAt().toString(), runs.answeredLaps(run.id(), studentId), run.answersReleased());
    }

    /** The first fetch fixes the student's questions for the lap; later fetches return the same list. */
    @Transactional
    public ServedLap lap(Me me, String runId, int lap) {
        return serve(me, playable(me, runId), lap);
    }

    /**
     * B57: the key that opens this student's bundle for the lap. Exactly like fetching the lap: the same checks,
     * and the first call fixes the questions and starts the student's time ({@code servedAt}).
     */
    @Transactional
    public QuizDtos.LapKey lapKey(Me me, String runId, int lap) {
        Run run = playable(me, runId);
        ServedLap served = serve(me, run, lap);
        return new QuizDtos.LapKey(lap, keys.keyFor(run.id(), me.id(), lap, served.questions()), served.servedAt(),
                served.answeredQuestionIds());
    }

    /**
     * B57: every lap of the run, locked, for a student on the register who typed a correct code (the caller
     * checked both). Nothing is claimed: no lap is served and no time starts. A lap this student was already
     * served is locked as it was served; any other in the order {@link QuestionOrder} will serve it.
     */
    public QuizDtos.LapBundles bundles(long runId, long studentId) {
        Run run = runs.find(runId).orElseThrow(PlayService::runNotFound);
        List<QuizDtos.LapBundle> laps = new ArrayList<>(run.laps());
        for (int lap = 1; lap <= run.laps(); lap++) {
            List<RunRepository.Served> rows = runs.served(run.id(), studentId, lap);
            if (rows.isEmpty()) {
                rows = runs.questions(QuestionOrder.serve(runs.approvedIds(run.quizId(), lap), run.randomise(),
                        runs.questionsPerStudent(run.quizId(), lap), run.id(), studentId, lap), lap);
            }
            laps.add(keys.seal(run.id(), studentId, lap, rows.stream().map(PlayService::view).toList()));
        }
        return new QuizDtos.LapBundles(String.valueOf(run.id()), laps);
    }

    /** What a student sees of a served question: never the correct option or the explanation. */
    static ServedQuestion view(RunRepository.Served q) {
        return new ServedQuestion(String.valueOf(q.questionId()), q.number(), q.topic(), q.text(), q.options(),
                q.seconds());
    }

    private ServedLap serve(Me me, Run run, int lap) {
        if (lap < 1 || lap > run.laps()) {
            throw ApiException.notFound("no_such_lap", "This quiz has no lap " + lap + ".");
        }
        if (afterGrace(run)) {
            throw ApiException.conflict("run_ended", "This quiz has ended.");
        }
        if (lap > run.unlockedLap()) {
            throw ApiException.conflict("lap_locked", "Lap " + lap + " isn't open yet.");
        }
        Instant now = clock.instant();
        if (runs.claimLap(run.id(), me.id(), lap, now)) {
            List<Long> ids = QuestionOrder.serve(runs.approvedIds(run.quizId(), lap), run.randomise(),
                    runs.questionsPerStudent(run.quizId(), lap), run.id(), me.id(), lap);
            runs.insertServed(run.id(), me.id(), lap, ids);
        }
        Instant servedAt = runs.servedAt(run.id(), me.id(), lap).orElse(now);
        List<ServedQuestion> questions = runs.served(run.id(), me.id(), lap).stream().map(PlayService::view).toList();
        return new ServedLap(lap, servedAt.toString(), questions, runs.answeredIds(run.id(), me.id(), lap));
    }

    /**
     * Stores answers once each. Time is the server's: from when the student was served the lap (or their previous
     * answer in it), capped at the question's seconds; a client {@code elapsedMs} may only lower it. Under
     * 300 ms gets no credit. Not one transaction: the answers are committed, and their database connection given
     * back, before the ranking is read (B49, see {@link RankingService}).
     */
    public AnswerAck answer(Me me, String runId, SubmitAnswersRequest req) {
        Run run = playable(me, runId);
        limiter.check(ANSWERS, String.valueOf(me.id()));
        if (afterGrace(run)) {
            throw ApiException.conflict("run_ended", "This quiz has ended.");
        }
        Stored stored = tx.execute(status -> store(me, run, req));
        return new AnswerAck(stored.acknowledged(), stored.results(), ranking.forStudent(run, me.id()));
    }

    private record Stored(List<String> acknowledged, List<AnswerResult> results) {
    }

    private Stored store(Me me, Run run, SubmitAnswersRequest req) {
        Map<Long, Target> served = new HashMap<>();
        for (Target t : runs.targets(run.id(), me.id())) {
            served.put(t.questionId(), t);
        }
        Map<Long, AnswerItem> items = new LinkedHashMap<>();
        Set<String> notServed = new LinkedHashSet<>();
        for (AnswerItem item : req.answers()) {
            Long id = parse(item.questionId());
            if (id == null || !served.containsKey(id)) {
                notServed.add(item.questionId());
            } else {
                items.putIfAbsent(id, item);
            }
        }
        if (!notServed.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "not_served", "Some answers are for questions you weren't given.",
                    Map.of("questionIds", List.copyOf(notServed)));
        }
        for (Long id : items.keySet()) {
            if (served.get(id).lap() > run.unlockedLap()) {
                throw ApiException.conflict("lap_locked", "That lap isn't open.");
            }
        }
        Instant now = clock.instant();
        // the new answers of each lap, in request order, share that lap's window on the server clock
        Map<Integer, List<Long>> newByLap = new LinkedHashMap<>();
        for (Long id : items.keySet()) {
            if (!served.get(id).answered()) {
                newByLap.computeIfAbsent(served.get(id).lap(), l -> new ArrayList<>()).add(id);
            }
        }
        Map<Long, Integer> times = new HashMap<>();
        newByLap.forEach((lap, ids) -> {
            Target first = served.get(ids.getFirst());
            Instant from = first.lastAnswerAt() != null && first.lastAnswerAt().isAfter(first.servedAt())
                    ? first.lastAnswerAt() : first.servedAt();
            List<Integer> claimed = ids.stream().map(id -> items.get(id).elapsedMs()).toList();
            List<Integer> seconds = ids.stream().map(id -> served.get(id).seconds()).toList();
            List<Integer> allotted = allot(Math.max(0, Duration.between(from, now).toMillis()), claimed, seconds);
            for (int i = 0; i < ids.size(); i++) {
                times.put(ids.get(i), allotted.get(i));
            }
        });
        Map<Long, Instant> deadlines = deadlines(served.values());
        List<String> acknowledged = new ArrayList<>();
        // B22: right/wrong per answer, from the stored mark, only while the run's quiz asks for it
        List<AnswerResult> results = run.instantFeedback() ? new ArrayList<>() : null;
        for (Map.Entry<Long, AnswerItem> entry : items.entrySet()) {
            Target t = served.get(entry.getKey());
            AnswerItem item = entry.getValue();
            String chosen = t.chosen();
            boolean marked = t.marked();
            Integer storedTime = t.timeMs();
            if (!t.answered()) {
                storedTime = times.get(t.questionId());
                int timeMs = times.get(t.questionId());
                // B51: stored either way (so the app stops resending), but never correct once it's too late
                boolean late = now.isAfter(deadlines.get(t.questionId()));
                boolean correct = !late && item.option() != null && item.option().equals(t.correct())
                        && timeMs >= MIN_CREDIT_MS;
                if (runs.insertAnswer(run.id(), me.id(), t.questionId(), t.lap(), item.option(), timeMs, correct,
                        now)) {
                    chosen = item.option();
                    marked = correct;
                } else if (results != null) {
                    // another request stored this answer first: report that one's mark
                    Mark first = runs.mark(run.id(), me.id(), t.questionId()).orElse(new Mark(null, false));
                    chosen = first.chosen();
                    marked = first.correct();
                }
            }
            acknowledged.add(String.valueOf(t.questionId()));
            // B58: the stored mark and the right letter, timeouts included, now that the answer is stored; a timeout
            // shows the letter only once its question's time really ran out, so instant timeouts can't collect the key
            if (results != null) {
                boolean realTimeout = storedTime != null
                        && storedTime >= t.seconds() * 1000L - TOLERANCE_MS;
                String letter = chosen != null || realTimeout ? t.correct() : null;
                results.add(new AnswerResult(String.valueOf(t.questionId()), marked, letter));
            }
        }
        return new Stored(acknowledged, results);
    }

    /**
     * B51: the latest moment each served question's answer still earns credit, on the server's clock. The question
     * at position p of a lap must arrive within the lap's start (when this student was first served it) plus the
     * seconds of questions 1..p plus p × {@link #LATE_ALLOWANCE}, so a student who uses the full time on every
     * question, sending each answer as it's given or all together, loses nothing, and a reload gives no extra time.
     */
    static Map<Long, Instant> deadlines(Iterable<Target> served) {
        Map<Integer, List<Target>> byLap = new HashMap<>();
        for (Target t : served) {
            byLap.computeIfAbsent(t.lap(), l -> new ArrayList<>()).add(t);
        }
        Map<Long, Instant> out = new HashMap<>();
        byLap.values().forEach(lap -> {
            lap.sort(java.util.Comparator.comparingInt(Target::number));
            long seconds = 0;
            for (int p = 0; p < lap.size(); p++) {
                Target t = lap.get(p);
                seconds += t.seconds();
                out.put(t.questionId(), t.servedAt().plusSeconds(seconds).plus(LATE_ALLOWANCE.multipliedBy(p + 1L)));
            }
        });
        return out;
    }

    /**
     * How much of the server's window a request may leave unaccounted for: network and rendering delays (1.5 s)
     * plus the right/wrong pop-up shown before the next question (B22, up to about 1 s), so the pause never costs
     * a student time.
     */
    static final long TOLERANCE_MS = 2_500;

    /**
     * Splits the server's measured window (since the lap was served, or since the student's previous stored
     * answer in it) over the new answers of one lap, in order. A client time may only lower an answer's time, and
     * together the answers must account for the whole window except {@link #TOLERANCE_MS} (or for all of their
     * question times, when the window is longer): claiming short times can't shrink a request's total by more
     * than that. An answer without a client time gets an even share of what is left. Each time is capped at its
     * question's seconds.
     */
    static List<Integer> allot(long windowMs, List<Integer> claimedMs, List<Integer> seconds) {
        int n = claimedMs.size();
        long[] time = new long[n];
        long[] cap = new long[n];
        long used = 0;
        long caps = 0;
        for (int i = 0; i < n; i++) {
            cap[i] = seconds.get(i) * 1000L;
            caps += cap[i];
            long remaining = Math.max(0, windowMs - used);
            Integer claimed = claimedMs.get(i);
            long t = claimed == null ? remaining / (n - i) : Math.min(claimed, remaining);
            time[i] = Math.min(Math.max(0, t), cap[i]);
            used += time[i];
        }
        // the floor applies to the request's total: spread any shortfall back, last answer first, up to each cap
        long shortfall = Math.min(Math.max(0, windowMs - TOLERANCE_MS), caps) - used;
        for (int i = n - 1; i >= 0 && shortfall > 0; i--) {
            long add = Math.min(shortfall, cap[i] - time[i]);
            time[i] += add;
            shortfall -= add;
        }
        List<Integer> out = new ArrayList<>(n);
        for (long t : time) {
            out.add((int) t);
        }
        return out;
    }

    public RankingSnapshot ranking(Me me, String runId) {
        Run run = playable(me, runId);
        return ranking.forStudent(run, me.id());
    }

    public StudentResult result(Me me, String runId) {
        Run run = playable(me, runId);
        RankingSnapshot r = ranking.forStudent(run, me.id());
        List<Scored> scored = runs.scored(run.id(), me.id());
        Map<String, int[]> topics = new LinkedHashMap<>();
        Map<Integer, int[]> laps = new LinkedHashMap<>();
        Instant last = null;
        boolean complete = !scored.isEmpty();
        for (Scored s : scored) {
            int hit = Boolean.TRUE.equals(s.answeredCorrectly()) ? 1 : 0;
            if (s.topic() != null) {
                int[] t = topics.computeIfAbsent(s.topic(), k -> new int[2]);
                t[0] += hit;
                t[1]++;
            }
            int[] l = laps.computeIfAbsent(s.lap(), k -> new int[2]);
            l[0] += hit;
            l[1]++;
            if (s.receivedAt() == null) {
                complete = false;
            } else if (last == null || s.receivedAt().isAfter(last)) {
                last = s.receivedAt();
            }
        }
        complete = complete && laps.size() == run.laps();
        return new StudentResult(r.status(), r.studentCount(), r.own(), r.topTen(), r.answersReleased(),
                String.valueOf(run.id()), run.title(), run.courseCode(), complete ? Objects.toString(last) : null,
                topics.entrySet().stream().map(e -> new TopicAccuracy(e.getKey(), share(e.getValue()))).toList(),
                laps.entrySet().stream().map(e -> new LapAccuracy(e.getKey(), share(e.getValue()))).toList());
    }

    public List<ReviewQuestion> review(Me me, String runId) {
        Run run = playable(me, runId);
        if (!run.answersReleased()) {
            throw ApiException.forbidden("answers_not_released", "Your lecturer hasn't released the answers yet.");
        }
        return runs.scored(run.id(), me.id()).stream().map(s -> new ReviewQuestion(String.valueOf(s.questionId()),
                s.lap(), s.number(), s.topic(), s.text(), s.options(), s.chosen(), s.correct(), s.explanation(),
                s.receivedAt() == null ? null : s.answeredCorrectly())).toList();
    }

    private boolean afterGrace(Run run) {
        return run.ended() && clock.instant().isAfter(run.endedAt().plus(RankingService.GRACE));
    }

    private static double share(int[] hitsOfTotal) {
        return hitsOfTotal[1] == 0 ? 0 : (double) hitsOfTotal[0] / hitsOfTotal[1];
    }

    private static Long parse(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static ApiException runNotFound() {
        return ApiException.notFound("run_not_found", "No such quiz run.");
    }
}
