package com.quiz.ai;

import com.quiz.ai.CoachRepository.CoachQuestion;
import com.quiz.ai.CoachRepository.CoachRun;
import com.quiz.ai.CoachRepository.Tries;
import com.quiz.course.CourseAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * B60: the AI coach. Every few seconds it looks at runs whose quiz has the coach on and writes at most one note per
 * run: a short note on a question that has just closed (everyone given it has answered, its lap is over, or the run
 * ended), or, after the run ends, one summary. It sends only the question, its options, the right letter and the
 * class's counts and times, never a student's name or answer, and frames examples for the course's programme. Each
 * lecturer has a monthly allowance, separate from question generation, counted per call before it is made (a TA's
 * lecture counts for their lecturer). A failed call is tried at most 3 times with a growing wait, then skipped;
 * the provider's own limit stops the pass. Nothing a student sees depends on it.
 */
@Service
public class CoachService {

    private static final Logger log = LoggerFactory.getLogger(CoachService.class);
    static final int MAX_CHARS = 1200;
    static final long SUMMARY_KEY = 0;
    /** Tries per question (or summary) before it is skipped; the wait doubles from {@link #RETRY_BASE_SECONDS}. */
    static final int MAX_TRIES = 3;
    static final long RETRY_BASE_SECONDS = 30;

    static final String SYSTEM = """
            You coach a university lecturer during a live classroom quiz. You only see one question (or a whole quiz),
            the right answer and how the class answered: counts and average times, never names. Write for the lecturer,
            in plain text with no markdown, under 90 words: what the counts suggest students misunderstand, then one
            short real-world example framed for the students' programme that would clear it up, then what to say or
            ask next. Be specific and practical. Never invent numbers you were not given.""";

    private final CoachRepository repo;
    private final CourseAccess access;
    private final QuestionGenerator generator;
    private final Clock clock;
    private final int monthlyNotes;

    public CoachService(CoachRepository repo, CourseAccess access, QuestionGenerator generator, Clock clock,
                        @Value("${app.ai.coach-monthly-notes:300}") int monthlyNotes) {
        this.repo = repo;
        this.access = access;
        this.generator = generator;
        this.clock = clock;
        this.monthlyNotes = monthlyNotes;
    }

    private com.quiz.common.AppSettings settings;

    /** B63: the admin's coach allowance (tests build this service without it and pass their own). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSettings(com.quiz.common.AppSettings settings) {
        this.settings = settings;
    }

    @Scheduled(fixedDelayString = "${app.ai.coach-tick-ms:5000}", initialDelayString = "${app.ai.coach-tick-ms:5000}")
    void tick() {
        run(clock.instant());
    }

    /** One pass over the runs as of {@code now}; returns how many notes were written. Public for tests. */
    public int run(Instant now) {
        if (!generator.configured()) {
            return 0;
        }
        int written = 0;
        for (CoachRun run : repo.runs(now)) {
            try {
                if (writeOne(run, now)) {
                    written++;
                }
            } catch (QuestionGenerator.ProviderLimit | QuestionGenerator.NotConfigured e) {
                // the provider's own limit (or a missing key) affects every run: stop this pass
                log.warn("AI coach paused: {}", e.getMessage());
                break;
            } catch (RuntimeException e) {
                // one run's failure (provider down, bad reply) must not stop the others; it is tried again later
                log.warn("AI coach note failed for quiz run {}: {}", run.runId(), e.getMessage());
            }
        }
        return written;
    }

    private boolean writeOne(CoachRun run, Instant now) {
        // a TA's lecture is paid for from their lecturer's allowance, as for question generation
        long payer = access.allowanceOwner(run.lecturerId());
        Instant monthStart = YearMonth.from(now.atZone(ZoneOffset.UTC)).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        int allowance = settings == null ? monthlyNotes
                : settings.get(com.quiz.common.AppSettings.Setting.AI_COACH_MONTHLY);
        if (repo.attemptsSince(payer, monthStart) >= allowance) {
            return false;
        }
        Set<Long> noted = new HashSet<>(repo.noted(run.runId()));
        List<CoachQuestion> questions = repo.questions(run.runId(), run.quizId(), run.unlockedLap());
        String programme = programme(run);
        boolean perQuestion = "questions".equals(run.mode()) || "both".equals(run.mode());
        boolean summary = "end".equals(run.mode()) || "both".equals(run.mode());
        if (perQuestion) {
            for (CoachQuestion q : questions) {
                if (!noted.contains(q.questionId()) && q.answered() > 0 && q.closed(run.unlockedLap(), run.ended())
                        && mayTry(run.runId(), q.questionId(), now)) {
                    repo.countAttempt(run.runId(), q.questionId(), payer, now);
                    String text = clean(generator.generate(new QuestionGenerator.Prompt(SYSTEM,
                            questionPrompt(run, programme, q))));
                    return repo.insert(run.runId(), q.questionId(), payer, text, now);
                }
            }
        }
        if (summary && run.ended() && !noted.contains(SUMMARY_KEY)
                && questions.stream().anyMatch(q -> q.answered() > 0) && mayTry(run.runId(), SUMMARY_KEY, now)) {
            repo.countAttempt(run.runId(), SUMMARY_KEY, payer, now);
            String text = clean(generator.generate(new QuestionGenerator.Prompt(SYSTEM,
                    summaryPrompt(run, programme, questions))));
            return repo.insert(run.runId(), SUMMARY_KEY, payer, text, now);
        }
        return false;
    }

    /** At most {@link #MAX_TRIES} per question, each after a doubling wait (30 s, 60 s); then it is skipped. */
    private boolean mayTry(long runId, long questionKey, Instant now) {
        Tries tries = repo.tries(runId, questionKey);
        if (tries == null) {
            return true;
        }
        if (tries.count() >= MAX_TRIES) {
            return false;
        }
        return !now.isBefore(tries.lastAt().plusSeconds(RETRY_BASE_SECONDS << (tries.count() - 1)));
    }

    private String programme(CoachRun run) {
        List<String> classes = repo.classNames(run.courseId());
        return classes.isEmpty() ? run.courseTitle() : String.join(", ", classes) + " (" + run.courseTitle() + ")";
    }

    static String questionPrompt(CoachRun run, String programme, CoachQuestion q) {
        return """
                Programme: %s
                Question (lap %d): %s
                A) %s
                B) %s
                C) %s
                D) %s
                Right answer: %s
                Given to %d students; %d answered: A %d, B %d, C %d, D %d; %d ran out of time; %d right.
                Average answer time: %s.
                Write the note for this question.""".formatted(programme, q.lap(), q.text(), q.options().get(0),
                q.options().get(1), q.options().get(2), q.options().get(3), q.correct(), q.served(), q.answered(),
                q.a(), q.b(), q.c(), q.d(), q.timedOut(), q.right(),
                q.avgTimeMs() == null ? "unknown" : String.format(Locale.ROOT, "%.1f s", q.avgTimeMs() / 1000.0));
    }

    static String summaryPrompt(CoachRun run, String programme, List<CoachQuestion> questions) {
        String lines = questions.stream().filter(q -> q.answered() > 0).map(q -> "- Lap %d Q%d (right: %s): %d of %d right; A %d, B %d, C %d, D %d, %d timed out. %s"
                .formatted(q.lap(), q.position(), q.correct(), q.right(), q.answered(), q.a(), q.b(), q.c(), q.d(),
                        q.timedOut(), q.text())).collect(Collectors.joining("\n"));
        return """
                Programme: %s
                The whole quiz has ended. Per question:
                %s
                Write the end-of-quiz summary instead of a single-question note: the two or three ideas to reteach
                first, each with one real-world example for this programme. Up to 120 words.""".formatted(programme, lines);
    }

    /** Plain text only (the sanitizer drops any markup), no control characters, at most {@link #MAX_CHARS}. */
    static String clean(String reply) {
        String text = PlainText.clean(reply == null ? "" : reply).replace("\r\n", "\n")
                .replaceAll("[\\p{Cntrl}&&[^\n]]", "").replaceAll("[*#`]+", "").strip();
        if (text.isEmpty()) {
            throw new IllegalStateException("empty coach reply");
        }
        return text.length() <= MAX_CHARS ? text : text.substring(0, MAX_CHARS - 1).strip() + "…";
    }
}
