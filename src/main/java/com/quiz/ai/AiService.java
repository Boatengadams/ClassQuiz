package com.quiz.ai;

import com.quiz.course.CourseAccess;

import com.quiz.ai.AiDtos.AiGenerationResult;
import com.quiz.ai.AiDtos.AiQuestionsRequest;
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
    private final int cap;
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
        this.cap = props.cap();
        this.dailyLimit = props.dailyLimit();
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
        return usage(repo.used(me.id(), month.toString()), month);
    }

    public AiGenerationResult generate(Staff me, AiQuestionsRequest in) {
        QuizCourse quiz = ownedQuiz(me, in.quizId());
        String kind = sourceKind(in);
        // no key: say so at once, before an attempt is counted or a PDF read (B16)
        if (!generator.configured()) {
            log.warn("AI provider {} has no key set", generator.provider());
            throw notConfigured();
        }
        // before any file is read or parsed, so a flood of uploads can't make the server parse PDFs
        limiter.check(GENERATE, String.valueOf(me.id()));
        // every attempt from here on counts for the day, whether it succeeds or not
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        if (!repo.takeAttempt(me.id(), today, dailyLimit)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ai_daily_limit",
                    "You have made today's " + dailyLimit + " AI generation attempts. Try again tomorrow.",
                    Map.of("attempts", repo.attempts(me.id(), today), "limit", dailyLimit,
                            "resetsAt", today.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toString()));
        }
        String source = switch (kind) {
            case "topic" -> in.topic();
            case "notes" -> in.notes();
            default -> PdfText.extract(bytes(in.file()));
        };

        // counted against the caller (an admin generating into someone's quiz spends their own allowance)
        YearMonth month = YearMonth.now(clock.withZone(ZoneOffset.UTC));
        String m = month.toString();
        if (!repo.reserve(me.id(), m, cap)) {
            int used = repo.used(me.id(), m);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ai_cap_reached",
                    "You have used this month's " + cap + " AI generations.",
                    Map.of("used", used, "cap", cap, "resetsAt", resetsAt(month)));
        }

        int laps = in.laps();
        int count = in.count();
        Prompt prompt = PromptBuilder.build(new PromptBuilder.Request(
                new PromptBuilder.Course(quiz.code(), quiz.title(), quiz.description()), kind, source, count,
                in.difficulty(), laps, in.realWorld() == null || in.realWorld()));
        String logSource = "file".equals(kind) ? "pdf" : kind;
        List<Draft> drafts;
        try {
            drafts = OptionShuffle.shuffleAll(draftsWithOneRetry(prompt, count, laps), random);
        } catch (NotConfigured e) {
            repo.release(me.id(), m);
            repo.log(me.id(), quiz.quizId(), generator.provider(), generator.model(), logSource, count, 0,
                    "unavailable");
            log.warn("AI provider {} refused this server's key: {}", generator.provider(), e.getMessage());
            throw notConfigured();
        } catch (ProviderLimit e) {
            repo.release(me.id(), m);
            repo.log(me.id(), quiz.quizId(), generator.provider(), generator.model(), logSource, count, 0,
                    "unavailable");
            log.warn("AI provider {} limit reached: {}", generator.provider(), e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_provider_limit",
                    "The AI provider's limit for this server is used up for now. Try again later; nothing was "
                            + "counted.");
        } catch (Unavailable e) {
            repo.release(me.id(), m);
            repo.log(me.id(), quiz.quizId(), generator.provider(), generator.model(), logSource, count, 0,
                    "unavailable");
            log.warn("AI provider {} unavailable: {}", generator.provider(), e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_unavailable",
                    "The AI service isn't available right now. Try again later; nothing was counted.");
        } catch (BadOutput e) {
            repo.release(me.id(), m);
            repo.log(me.id(), quiz.quizId(), generator.provider(), generator.model(), logSource, count, 0,
                    "bad_output");
            log.warn("AI provider {} gave invalid questions twice: {}", generator.provider(), e.getMessage());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "ai_bad_output",
                    "The AI didn't return usable questions. Try again; nothing was saved or counted.");
        }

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
        return new AiGenerationResult(questions, usage(repo.used(me.id(), m), month));
    }

    private List<Draft> draftsWithOneRetry(Prompt prompt, int count, int laps) {
        try {
            return DraftParser.parse(generator.generate(prompt), count, laps);
        } catch (BadOutput first) {
            log.info("AI reply was not valid questions ({}); retrying once", first.getMessage());
            return DraftParser.parse(generator.generate(prompt), count, laps);
        }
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
        return new AiUsage(month.toString(), used, cap, Math.max(0, cap - used), resetsAt(month));
    }

    static String resetsAt(YearMonth month) {
        return month.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC).toString();
    }

    private static ApiException quizNotFound() {
        return ApiException.notFound("quiz_not_found", "No such quiz.");
    }
}
