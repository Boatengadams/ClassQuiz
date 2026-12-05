package com.quiz.attendance;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.quiz.attendance.AttendanceDtos.StreamTicket;
import com.quiz.attendance.AttendanceDtos.StreamTicketRequest;
import com.quiz.common.ApiException;
import com.quiz.common.RateLimiter;
import com.quiz.common.RateLimiter.Limit;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

/**
 * One-time tickets for SSE streams (EventSource can't send a bearer header). Each is bound to its caller and one
 * stream, lives 60 seconds and works once. Only a hash of the ticket is kept.
 */
@Service
public class StreamTickets {

    static final Duration TTL = Duration.ofSeconds(60);
    static final Limit ISSUE = new Limit("stream-ticket", 60, Duration.ofMinutes(10));

    /** Who the ticket is for and which stream it opens. */
    public record Ticket(Who owner, String stream, long id, Instant expiresAt) {

        /** The caller the ticket was issued to (a student, lecturer or admin id). */
        public long ownerId() {
            return owner.id();
        }

        public boolean ownerIsStudent() {
            return owner.student();
        }
    }

    private final Cache<String, Ticket> tickets = Caffeine.newBuilder()
            .expireAfterWrite(TTL)
            .maximumSize(100_000)
            .build();
    private final SecureRandom random = new SecureRandom();
    private final LectureSessionService sessions;
    private final LectureQuizzes quizzes;
    private final RateLimiter limiter;
    private final Clock clock;

    public StreamTickets(LectureSessionService sessions, LectureQuizzes quizzes, RateLimiter limiter, Clock clock) {
        this.sessions = sessions;
        this.quizzes = quizzes;
        this.limiter = limiter;
        this.clock = clock;
    }

    public StreamTicket issue(Who caller, StreamTicketRequest req) {
        limiter.check(ISSUE, caller.type() + ":" + caller.id());
        long id;
        if ("lecture".equals(req.stream())) {
            if (!caller.staff()) {
                throw ApiException.forbidden("forbidden", "Only the lecturer can watch this lecture.");
            }
            id = LectureSessionService.id(req.id(), "lecture_session_not_found", "No such lecture session.");
            checkLecture(caller, id);
        } else {
            if (!caller.student()) {
                throw ApiException.forbidden("forbidden", "Only students open the play stream.");
            }
            id = LectureSessionService.id(req.id(), "run_not_found", "No such quiz run.");
            quizzes.checkPlayStream(caller.id(), id);
        }
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Instant expiresAt = clock.instant().plus(TTL);
        tickets.put(hash(ticket), new Ticket(caller, req.stream(), id, expiresAt));
        return new StreamTicket(ticket, expiresAt.toString());
    }

    /** A lecturer for their own course's session, an admin for any: else 403 (404 when it doesn't exist). */
    void checkLecture(Who owner, long lectureSessionId) {
        LectureSessionRepository.SessionRow row = sessions.find(lectureSessionId)
                .orElseThrow(LectureSessionService::notFound);
        if (!owner.staff() || !(owner.admin() || row.lecturerId() == owner.id())) {
            throw ApiException.forbidden("forbidden", "You can't watch this lecture.");
        }
    }

    /** Uses a ticket up. Throws 401 {@code ticket_invalid} when it is missing, expired, used or for another stream type. */
    public Ticket redeem(String ticket, String stream) {
        Ticket found = ticket == null || ticket.isBlank() ? null : tickets.asMap().remove(hash(ticket));
        if (found == null || clock.instant().isAfter(found.expiresAt()) || !found.stream().equals(stream)) {
            throw ApiException.unauthorized("ticket_invalid", "This stream ticket is not valid. Get a new one.");
        }
        return found;
    }

    private static String hash(String ticket) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(ticket.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
