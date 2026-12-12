package com.quiz.identity;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.RateLimiter;
import com.quiz.common.Tokens;
import com.quiz.identity.AuthService.Session;
import com.quiz.identity.StudentRepository.RegisterEntry;
import com.quiz.identity.StudentRepository.Student;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * Google sign-in for students. A Google account ({@code sub}) is linked once to one student by index number +
 * ref; after that, Google sign-in is automatic. Failed attempts lock that Google account out of that index after
 * 3, and 10 on one index in 24 hours (any accounts) raise an admin alert. 10 on one index within an hour (any
 * accounts) refuse further attempts on it (B26) until they age out or an admin unlinks.
 */
@Service
public class LinkService {

    static final Duration PENDING_TTL = Duration.ofMinutes(10);
    static final int LOCK_AFTER = 3;
    static final int ALERT_AFTER = 10;
    static final Duration ALERT_WINDOW = Duration.ofHours(24);
    static final RateLimiter.Limit LINK = new RateLimiter.Limit("student-link", 10, Duration.ofMinutes(10));
    /**
     * B26: failed attempts on one index, from any Google accounts, allowed per {@link #INDEX_WINDOW}. Beyond it the
     * index is refused for everyone until the window moves on, so a ref can't be guessed with many accounts.
     */
    static final int INDEX_LIMIT = 10;
    static final Duration INDEX_WINDOW = Duration.ofHours(1);
    /** Attempts on one index run one at a time (B26), so simultaneous guesses can't all pass the limit check. */
    private static final int STRIPES = 64;
    /** The register's index format (CourseDtos.ID_PATTERN), at most 30 characters. */
    private static final Pattern INDEX = Pattern.compile("^[A-Za-z0-9/-]{1,30}$");

    /** What the Google callback does next. */
    public sealed interface GoogleResult {
    }

    /** Already linked: signed in (Google alone, so not passkey-verified). */
    public record SignedIn(Session session) implements GoogleResult {
    }

    /** Not linked: the raw token for the {@code cq_link} cookie. */
    public record LinkRequired(String linkToken) implements GoogleResult {

        @Override
        public String toString() {
            return "LinkRequired[***]";
        }
    }

    /** Exactly one of {@code refNumber} and {@code linkCode} (B47). */
    public record LinkInput(String indexNumber, String refNumber, String linkCode, Boolean consent,
                            String consentVersion) {

        @Override
        public String toString() {
            return "LinkInput[indexNumber=" + indexNumber + ", refNumber=***, linkCode=***]";
        }
    }

    private final StudentRepository students;
    private final LinkCodeRepository linkCodes;
    private final AuthService auth;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final ReentrantLock[] stripes = new ReentrantLock[STRIPES];

    public LinkService(StudentRepository students, LinkCodeRepository linkCodes, AuthService auth,
                       RateLimiter rateLimiter, AuditService audit, Clock clock,
                       PlatformTransactionManager transactions) {
        this.students = students;
        this.linkCodes = linkCodes;
        this.auth = auth;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new ReentrantLock();
        }
    }

    /** After Google has confirmed the account: sign in if linked, else start a 10-minute pending link. */
    @Transactional
    public GoogleResult afterGoogle(String sub) {
        if (sub == null || sub.isBlank()) {
            throw new IllegalArgumentException("Google returned no subject");
        }
        Student linked = students.findByGoogleSub(sub).orElse(null);
        if (linked != null) {
            audit.record(new Actor("STUDENT", String.valueOf(linked.id())), "student.google_sign_in",
                    "student:" + linked.id());
            return new SignedIn(auth.startStudentSession(linked, false));
        }
        Instant now = clock.instant();
        students.deleteExpiredPending(now);
        String token = Tokens.random();
        students.insertPending(Tokens.sha256(token), sub, now.plus(PENDING_TTL));
        return new LinkRequired(token);
    }

    /**
     * Links the pending Google account to the student with this index, if the ref matches every register row
     * holding the index. Failures are counted even though the request fails, so an {@link ApiException} commits
     * instead of rolling back. Attempts on the same index wait for each other until the previous one has committed
     * (B26), so the limit checks always see every earlier failure. In memory: this holds for one app instance.
     */
    public Session link(String linkToken, LinkInput raw) {
        boolean hasRef = raw.refNumber() != null;
        if (hasRef == (raw.linkCode() != null)
                || (hasRef ? raw.refNumber() : raw.linkCode()).isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "Some fields are invalid.",
                    Map.of("fields", Map.of(hasRef ? "refNumber" : "linkCode",
                            "send exactly one of refNumber and linkCode")));
        }
        LinkInput in = new LinkInput(canonicalIndex(raw.indexNumber()), raw.refNumber(), raw.linkCode(),
                raw.consent(), raw.consentVersion());
        String key = in.indexNumber().toLowerCase(Locale.ROOT);
        ReentrantLock lock = stripes[Math.floorMod(key.hashCode(), STRIPES)];
        lock.lock();
        try {
            Object outcome = tx.execute(status -> {
                try {
                    return linkInTransaction(linkToken, in);
                } catch (ApiException refused) {
                    return refused;
                }
            });
            if (outcome instanceof ApiException refused) {
                throw refused;
            }
            return (Session) outcome;
        } finally {
            lock.unlock();
        }
    }

    /**
     * The index as the register stores it: NFKC (full-width digits become 0-9), trimmed, and only
     * {@code A-Z a-z 0-9 / -} (the register's own rule), else 400 {@code validation_failed}. The database compares
     * index numbers ignoring case, accents and width, so this leaves case as the only difference between inputs that
     * name the same index, and the lock key folds case: every such input waits on the same lock.
     */
    static String canonicalIndex(String value) {
        String index = value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC).strip();
        if (!INDEX.matcher(index).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "Some fields are invalid.",
                    Map.of("fields", Map.of("indexNumber", "only letters, digits, / and -")));
        }
        return index;
    }

    private Session linkInTransaction(String linkToken, LinkInput in) {
        Instant now = clock.instant();
        String tokenHash = linkToken == null || linkToken.isBlank() ? null : Tokens.sha256(linkToken);
        String sub = tokenHash == null ? null : students.pendingSub(tokenHash, now).orElse(null);
        if (sub == null) {
            throw ApiException.unauthorized("link_session_missing",
                    "Your Google sign-in has expired. Continue with Google again.");
        }
        if (!Boolean.TRUE.equals(in.consent())) {
            throw ApiException.badRequest("consent_required", "Accept the data-protection notice to continue.");
        }
        rateLimiter.check(LINK, "google:" + sub);
        String index = in.indexNumber().trim();
        if (students.failures(index, sub) >= LOCK_AFTER) {
            throw locked();
        }
        students.nthNewestFailureSince(index, now.minus(INDEX_WINDOW), INDEX_LIMIT).ifPresent(oldest -> {
            long seconds = Math.max(1, Duration.between(now, oldest.plus(INDEX_WINDOW)).toSeconds() + 1);
            throw ApiException.rateLimited(seconds);
        });
        if (students.findByGoogleSub(sub).isPresent()) {
            // this Google account is already linked to another student
            throw alreadyLinked();
        }

        List<RegisterEntry> rows = students.registerEntries(index);
        if (in.linkCode() != null) {
            return linkWithCode(sub, tokenHash, index, rows, in, now);
        }
        String ref = in.refNumber().trim().toLowerCase(Locale.ROOT);
        boolean matches = !rows.isEmpty()
                && rows.stream().allMatch(r -> r.refId().trim().toLowerCase(Locale.ROOT).equals(ref));
        if (!matches) {
            boolean conflict = rows.stream().map(r -> r.refId().trim().toLowerCase(Locale.ROOT)).distinct().count() > 1;
            throw failed(sub, index, conflict ? "ref_conflict" : rows.isEmpty() ? "unknown_index" : "wrong_ref", now,
                    false);
        }

        Student student = students.ensure(index);
        if (student.linked()) {
            throw alreadyLinked();
        }
        String name = rows.getFirst().name();
        String hash = StudentLinkLookup.refHash(student.indexNumber(), in.refNumber());
        if (!students.link(student.id(), sub, name, hash, now, in.consentVersion())) {
            throw alreadyLinked();
        }
        students.deletePending(tokenHash);
        linkCodes.deletePending(student.id());   // linked: a code issued earlier must not work after an unlink
        audit.record(new Actor("STUDENT", String.valueOf(student.id())), "student.link", "student:" + student.id(),
                null, Map.of("indexNumber", student.indexNumber(), "consentVersion", in.consentVersion(),
                        "method", "ref"));
        return auth.startStudentSession(students.findById(student.id()).orElseThrow(), false);
    }

    /**
     * B47: the admin's one-time code proves the index instead of the ref, so a ref conflict doesn't block it. A
     * wrong, used or expired code is a failed attempt like a wrong ref. The code is used up only on success: it is
     * checked before the "already linked" test and used after it, as this transaction commits on refusals.
     */
    private Session linkWithCode(String sub, String tokenHash, String index, List<RegisterEntry> rows, LinkInput in,
                                 Instant now) {
        String codeHash = LinkCodes.hash(in.linkCode());
        Student student = students.findByIndex(index).orElse(null);
        if (student == null || !linkCodes.isValid(student.id(), codeHash, now)) {
            throw failed(sub, index, "wrong_link_code", now, true);
        }
        if (student.linked()) {
            throw alreadyLinked();
        }
        String name = rows.isEmpty() ? student.displayName() : rows.getFirst().name();
        // the register's ref when its rows agree, so the "linked student's ref must match" check keeps working;
        // none when they disagree (the case the code is for) or there are no rows
        List<String> refs = rows.stream().map(r -> r.refId().trim()).distinct().toList();
        boolean oneRef = refs.stream().map(r -> r.toLowerCase(Locale.ROOT)).distinct().count() == 1;
        String refHash = oneRef ? StudentLinkLookup.refHash(student.indexNumber(), refs.getFirst()) : null;
        if (!linkCodes.use(student.id(), codeHash, now)
                || !students.link(student.id(), sub, name, refHash, now, in.consentVersion())) {
            throw alreadyLinked();
        }
        students.deletePending(tokenHash);
        audit.record(new Actor("STUDENT", String.valueOf(student.id())), "student.link", "student:" + student.id(),
                null, Map.of("indexNumber", student.indexNumber(), "consentVersion", in.consentVersion(),
                        "method", "link_code"));
        return auth.startStudentSession(students.findById(student.id()).orElseThrow(), false);
    }

    private ApiException failed(String sub, String index, String why, Instant now, boolean code) {
        int failures = students.recordFailure(index, sub, LOCK_AFTER, now);
        Actor actor = new Actor("GOOGLE", sub);
        audit.record(actor, "student.link_failed", "index:" + index, null,
                Map.of("why", why, "failures", failures));
        int recent = students.failedAttemptsSince(index, now.minus(ALERT_WINDOW));
        if (recent == ALERT_AFTER) {
            audit.record(actor, "student.link_alert", "index:" + index, null, Map.of("failedAttempts24h", recent));
        }
        if (failures >= LOCK_AFTER) {
            return locked();
        }
        if (code) {
            return ApiException.badRequest("link_code_invalid",
                    "That link code doesn't work for this index number. Check it, or ask your admin for a new one.");
        }
        return ApiException.badRequest("link_failed",
                "The index number and ref number don't match the register. Check both and try again.");
    }

    private static ApiException locked() {
        return new ApiException(HttpStatus.LOCKED, "link_locked",
                "Too many failed attempts with this Google account. Ask an admin to unlock your account.");
    }

    private static ApiException alreadyLinked() {
        return ApiException.conflict("already_linked",
                "This student or Google account is already linked. Ask an admin if this is wrong.");
    }
}
