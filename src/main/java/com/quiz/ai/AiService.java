package com.quiz.ai;

import com.quiz.course.CourseAccess;

import com.quiz.ai.AiDtos.AiGenerationResult;
import com.quiz.ai.AiDtos.AiQuestionsRequest;
import com.quiz.ai.AiDtos.AiRewriteRequest;
import com.quiz.ai.AiDtos.AiRewriteResult;
import com.quiz.ai.AiDtos.AiUsage;
import com.quiz.ai.AiRepository.QuizCourse;
import com.quiz.ai.DraftParser.BadOutput;
import com.quiz.ai.DraftParser.Draft;
import com.quiz.ai.QuestionGenerator.Prompt;
import com.quiz.ai.QuestionGenerator.NotConfigured;
import com.quiz.ai.QuestionGenerator.ProviderLimit;
import com.quiz.ai.QuestionGenerator.Unavailable;
import com.quiz.common.ApiException;
import com.quiz.common.RateLimiter;
import com.quiz.quiz.QuizDtos.QuizQuestion;
import com.quiz.quiz.QuizRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * Drafts quiz questions with the configured provider. Order: the caller manages the quiz, exactly one source,
 * the per-lecturer rate limit, one attempt from the daily limit (never given back), the PDF (if any) is read, then
 * one generation is taken from the monthly cap. An
 * invalid reply is retried once; a failure gives the generation back. Drafts are saved with status {@code draft}
 * and {@code aiGenerated}, and can't be played until the lecturer approves them.
 */
@Service
public class AiService {

    private static final Logger log = LoggerFactory.getLogger(AiService.class);

    static final RateLimiter.Limit GENERATE = new RateLimiter.Limit("ai-generate", 3, Duration.ofMinutes(1));

    private final QuestionGenerator generator;
    private final AiRepository repo;
    private final QuizRepository quizzes;
    private final RateLimiter limiter;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int configuredCap;
    private com.quiz.common.AppSettings settings;

    /** B63: the admin's monthly cap (the configured value is its default). */
    @org.springframework.beans.factory.annotation.Autowired
    void setSettings(com.quiz.common.AppSettings settings) {
        this.settings = settings;
    }

    private int cap() {
        return settings == null ? configuredCap : settings.get(com.quiz.common.AppSettings.Setting.AI_MONTHLY_CAP);
    }
    private final int dailyLimit;
    private final CourseAccess access;
    private final RandomGenerator random = new SecureRandom();

    public AiService(QuestionGenerator generator, AiRepository repo, QuizRepository quizzes, RateLimiter limiter,
                     TransactionTemplate tx, Clock clock, AiProperties props, CourseAccess access) {
        this.access = access;
        this.generator = generator;
        this.repo = repo;
        this.quizzes = quizzes;
        this.limiter = limiter;
        this.tx = tx;
        this.clock = clock;
        this.configuredCap = props.cap();
        this.dailyLimit = props.dailyLimit();
    }

    /** B46: the account whose allowance the caller spends (a TA spends their lecturer's). */
    private long payer(Staff me) {
        return access.allowanceOwner(me.id());
    }

    /** The caller: a lecturer or admin id from the access token. */
    public record Staff(long id, boolean admin) {
    }

    private static ApiException notConfigured() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_not_configured",
                "AI isn't set up on this server: the admin needs to add a valid AI key. Nothing was counted.");
    }

    public AiUsage usage(Staff me) {
        YearMonth month = YearMonth.now(clock.withZone(ZoneOffset.UTC));
        return usage(repo.used(payer(me), month.toString()), month);
    }

    public AiGenerationResult generate(Staff me, AiQuestionsRequest in) {
        QuizCourse quiz = ownedQuiz(me, in.quizId());
        String kind = sourceKind(in);
        if (in.perLap() != null && in.perLap() * in.laps() > 20) {
            throw ApiException.badRequest("validation_failed",
                    "Ask for at most 20 questions in all: lower the number per lap or the laps.");
        }
        // no key: say so at once, before an attempt is counted or a PDF read (B16)
        if (!generator.configured()) {
            log.warn("AI provider {} has no key set", generator.provider());
            throw notConfigured();
        }
        // before any file is read or parsed, so a flood of uploads can't make the server parse PDFs
        limiter.check(GENERATE, String.valueOf(me.id()));
        // every attempt from here on counts for the day, whether it succeeds or not
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        if (!repo.takeAttempt(payer(me), today, dailyLimit)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ai_daily_limit",
                    "You have made today's " + dailyLimit + " AI generation attempts. Try again tomorrow.",
                    Map.of("attempts", repo.attempts(payer(me), today), "limit", dailyLimit,
                            "resetsAt", today.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toString()));
        }
        String source = switch (kind) {
            case "topic" -> in.topic();
            case "notes" -> in.notes();
            default -> PdfText.extract(bytes(in.file()));
        };

        // counted against the caller (an admin generating into someone's quiz spends their own allowance; a TA spends
        // their lecturer's, B46)
        YearMonth month = YearMonth.now(clock.withZone(ZoneOffset.UTC));
        String m = month.toString();
        if (!repo.reserve(payer(me), m, cap())) {
            int used = repo.used(payer(me), m);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ai_cap_reached",
                    "You have used this month's " + cap() + " AI generations.",
                    Map.of("used", used, "cap", cap(), "resetsAt", resetsAt(month)));
        }

        int laps = in.laps();
        int count = in.perLap() != null ? in.perLap() * laps : in.count();
        // a few extra, so drafts the quality check drops can be replaced (B20)
        int ask = count + QualityCheck.extra(count);
        List<String> existing = repo.existingTexts(quiz.quizId(), -1);
        Prompt prompt = PromptBuilder.build(new PromptBuilder.Request(
                new PromptBuilder.Course(quiz.code(), quiz.title(), quiz.description()), kind, source, ask,
                in.difficulty(), laps, in.realWorld() == null || in.realWorld(), in.style(), in.perLap(), existing));
        String logSource = "file".equals(kind) ? "pdf" : kind;
        List<Draft> drafts = OptionShuffle.shuffleAll(spend(me, quiz.quizId(), logSource, count, m,
                () -> QualityCheck.fit(draftsWithOneRetry(prompt, ask, laps, existing), count, laps, in.perLap())),
                random);

        Set<Long> saved = new HashSet<>();
        tx.executeWithoutResult(status -> {
            repo.lockQuiz(quiz.quizId());
            repo.ensureLaps(quiz.quizId(), laps);
            saved.addAll(repo.insertDrafts(quiz.quizId(), drafts, in.seconds()));
            quizzes.touch(quiz.quizId());
            repo.log(me.id(), quiz.quizId(), generator.provider(), generator.model(), logSource, count,
                    drafts.size(), "ok");
        });
        List<QuizQuestion> questions = quizzes.questions(quiz.quizId()).stream()
                .filter(q -> saved.contains(q.id()))
                .map(q -> new QuizQuestion(String.valueOf(q.id()), q.lap(), q.position(), q.topic(), q.text(),
                        q.options(), q.correct(), q.explanation(), q.seconds(), q.status(), q.aiGenerated()))
                .toList();
        return new AiGenerationResult(questions, usage(repo.used(payer(me), m), month));
    }

    /** Valid drafts that pass the quality check; a reply with none is retried once like an invalid one. */
    private List<Draft> draftsWithOneRetry(Prompt prompt, int count, int laps, List<String> existing) {
        try {
            return usable(generator.generate(prompt), count, laps, existing);
        } catch (BadOutput first) {
            log.info("AI reply was not valid questions ({}); retrying once", first.getMessage());
            return usable(generator.generate(prompt), count, laps, existing);
        }
    }

    private static List<Draft> usable(String reply, int count, int laps, List<String> existing) {
        List<Draft> good = QualityCheck.keepGood(DraftParser.parse(reply, count, laps), existing);
        if (good.isEmpty()) {
            throw new BadOutput("no usable questions after the quality check");
        }
        return good;
    }

    /**
     * Runs one generation that has already taken its attempt and its monthly reservation: on a provider or output
     * failure the reservation is given back, the attempt is logged, and the matching API error is thrown.
     */
    private <T> T spend(Staff me, long quizId, String logSource, int requested, String month, Supplier<T> work) {
        try {
            return work.get();
        } catch (NotConfigured e) {
            repo.release(payer(me), month);
            repo.log(me.id(), quizId, generator.provider(), generator.model(), logSource, requested, 0, "unavailable");
            log.warn("AI provider {} refused this server's key: {}", generator.provider(), e.getMessage());
            throw notConfigured();
        } catch (ProviderLimit e) {
            repo.release(payer(me), month);
            repo.log(me.id(), quizId, generator.provider(), generator.model(), logSource, requested, 0, "unavailable");
            log.warn("AI provider {} limit reached: {}", generator.provider(), e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_provider_limit",
                    "The AI provider's limit for this server is used up for now. Try again later; nothing was "
                            + "counted.");
        } catch (Unavailable e) {
            repo.release(payer(me), month);
            repo.log(me.id(), quizId, generator.provider(), generator.model(), logSource, requested, 0, "unavailable");
            log.warn("AI provider {} unavailable: {}", generator.provider(), e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_unavailable",
                    "The AI service isn't available right now. Try again later; nothing was counted.");
        } catch (BadOutput e) {
            repo.release(payer(me), month);
            repo.log(me.id(), quizId, generator.provider(), generator.model(), logSource, requested, 0, "bad_output");
            log.warn("AI provider {} gave invalid questions twice: {}", generator.provider(), e.getMessage());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "ai_bad_output",
                    "The AI didn't return usable questions. Try again; nothing was saved or counted.");
        }
    }

    /** The per-minute limit, one daily attempt and one monthly generation; returns the month taken from. */
    private String takeGeneration(Staff me) {
        limiter.check(GENERATE, String.valueOf(me.id()));
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        if (!repo.takeAttempt(payer(me), today, dailyLimit)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ai_daily_limit",
                    "You have made today's " + dailyLimit + " AI generation attempts. Try again tomorrow.",
                    Map.of("attempts", repo.attempts(payer(me), today), "limit", dailyLimit,
                            "resetsAt", today.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toString()));
        }
        YearMonth month = YearMonth.now(clock.withZone(ZoneOffset.UTC));
        if (!repo.reserve(payer(me), month.toString(), cap())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ai_cap_reached",
                    "You have used this month's " + cap() + " AI generations.",
                    Map.of("used", repo.used(payer(me), month.toString()), "cap", cap(), "resetsAt", resetsAt(month)));
        }
        return month.toString();
    }

    /**
     * B20: rewrites one draft in place, or makes it harder or easier. Only drafts (never a question students may
     * have played); the same access, limits, counting and errors as generating.
     */
    public AiRewriteResult rewrite(Staff me, String questionId, AiRewriteRequest in) {
        long id;
        try {
            id = Long.parseLong(questionId);
        } catch (NumberFormatException | NullPointerException e) {
            throw questionNotFound();
        }
        AiRepository.Question q = repo.question(id).orElseThrow(AiService::questionNotFound);
        QuizCourse quiz = repo.quizCourse(q.quizId()).orElseThrow(AiService::questionNotFound);
        if (!access.canManage(me.admin(), me.id(), quiz.courseId())) {
            throw questionNotFound();
        }
        if (!"draft".equals(q.status())) {
            throw notDraft();
        }
        if (!generator.configured()) {
            log.warn("AI provider {} has no key set", generator.provider());
            throw notConfigured();
        }
        String m = takeGeneration(me);
        List<String> existing = repo.existingTexts(quiz.quizId(), id);
        Prompt prompt = PromptBuilder.rewrite(new PromptBuilder.Rewrite(
                new PromptBuilder.Course(quiz.code(), quiz.title(), quiz.description()), in.mode(), q.text(),
                q.options(), q.correct(), q.explanation(), q.topic(), true, existing));
        Draft made = spend(me, quiz.quizId(), "rewrite", 1, m,
                () -> draftsWithOneRetry(prompt, 1, 1, existing).getFirst());
        Draft shuffled = OptionShuffle.shuffleAll(List.of(new Draft(q.lap(), made.topic(), made.text(),
                made.options(), made.correct(), made.explanation())), random).getFirst();
        boolean replaced = Boolean.TRUE.equals(tx.execute(status -> {
            repo.lockQuiz(quiz.quizId());
            if (!repo.replaceDraft(id, shuffled)) {
                return false;
            }
            quizzes.touch(quiz.quizId());
            repo.log(me.id(), quiz.quizId(), generator.provider(), generator.model(), "rewrite", 1, 1, "ok");
            return true;
        }));
        if (!replaced) {
            // approved (or deleted) while the model was writing: nothing changed, so nothing is counted
            repo.release(payer(me), m);
            throw notDraft();
        }
        QuizQuestion question = quizzes.questions(quiz.quizId()).stream().filter(x -> x.id() == id)
                .map(x -> new QuizQuestion(String.valueOf(x.id()), x.lap(), x.position(), x.topic(), x.text(),
                        x.options(), x.correct(), x.explanation(), x.seconds(), x.status(), x.aiGenerated()))
                .findFirst().orElseThrow(AiService::questionNotFound);
        YearMonth month = YearMonth.parse(m);
        return new AiRewriteResult(question, usage(repo.used(payer(me), m), month));
    }

    private static ApiException questionNotFound() {
        return ApiException.notFound("question_not_found", "No such question.");
    }

    private static ApiException notDraft() {
        return ApiException.conflict("question_not_draft",
                "Only draft questions can be rewritten with AI. Edit an approved question by hand.");
    }

    private QuizCourse ownedQuiz(Staff me, String quizId) {
        long id;
        try {
            id = Long.parseLong(quizId);
        } catch (NumberFormatException | NullPointerException e) {
            throw quizNotFound();
        }
        QuizCourse quiz = repo.quizCourse(id).orElseThrow(AiService::quizNotFound);
        if (!access.canManage(me.admin(), me.id(), quiz.courseId())) {
            throw quizNotFound();
        }
        return quiz;
    }

    /** {@code topic}, {@code notes} or {@code file}; exactly one must be given. */
    static String sourceKind(AiQuestionsRequest in) {
        boolean topic = in.topic() != null && !in.topic().isBlank();
        boolean notes = in.notes() != null && !in.notes().isBlank();
        boolean file = in.file() != null && !in.file().isEmpty();
        if ((topic ? 1 : 0) + (notes ? 1 : 0) + (file ? 1 : 0) != 1) {
            throw ApiException.badRequest("invalid_source", "Give exactly one source: a topic, notes or a PDF.");
        }
        return topic ? "topic" : notes ? "notes" : "file";
    }

    private static byte[] bytes(MultipartFile file) {
        if (file.getSize() > PdfText.MAX_BYTES) {
            throw PdfText.tooLarge();
        }
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("validation_failed", "The file could not be read.");
        }
    }

    private AiUsage usage(int used, YearMonth month) {
        return new AiUsage(month.toString(), used, cap(), Math.max(0, cap() - used), resetsAt(month));
    }

    static String resetsAt(YearMonth month) {
        return month.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC).toString();
    }

    private static ApiException quizNotFound() {
        return ApiException.notFound("quiz_not_found", "No such quiz.");
    }
}
