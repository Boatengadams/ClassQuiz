package com.quiz.push;

import com.quiz.common.ApiException;
import com.quiz.common.RateLimiter;
import com.quiz.common.RateLimiter.Limit;
import com.quiz.push.PushDtos.PushSubscription;
import com.quiz.push.PushRepository.Owner;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/** Saving and removing a signed-in user's push subscriptions (B40). */
@Service
public class PushService {

    static final int MAX_PER_USER = 5;
    static final Limit SUBSCRIPTIONS = new Limit("push_subscriptions", 20, Duration.ofMinutes(10));

    private final PushRepository repo;
    private final PushKeys keys;
    private final RateLimiter limiter;
    private final Clock clock;

    PushService(PushRepository repo, PushKeys keys, RateLimiter limiter, Clock clock) {
        this.repo = repo;
        this.keys = keys;
        this.limiter = limiter;
        this.clock = clock;
    }

    public Optional<String> publicKey() {
        return keys.vapid().map(Vapid::publicKey);
    }

    /** Saves the device for the caller: idempotent by endpoint, moving it from another user if it changed hands. */
    @Transactional
    public void subscribe(Owner owner, PushSubscription body) {
        limiter.check(SUBSCRIPTIONS, key(owner));
        if (!keys.enabled()) {
            throw ApiException.conflict("push_not_configured", "Notifications aren't available on this server.");
        }
        if (owner.staff() ? !repo.lecturerExists(owner.id()) : !repo.studentIsLinked(owner.id())) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
        String endpoint = body.endpoint();
        if (!PushEndpoints.allowed(endpoint)) {
            throw ApiException.badRequest("invalid_push_endpoint", "This browser's push service isn't supported.");
        }
        if (!EcKeys.isValidPublic(decode(body.keys().p256dh())) || decode(body.keys().auth()).length != 16) {
            throw ApiException.badRequest("validation_failed", "The subscription keys are not valid.");
        }
        Optional<Owner> current = repo.ownerForUpdate(endpoint);
        boolean mine = current.isPresent() && current.get().id() == owner.id()
                && current.get().staff() == owner.staff();
        if (!mine && repo.countForUpdate(owner) >= MAX_PER_USER) {
            throw ApiException.conflict("too_many_subscriptions",
                    "Notifications are on for 5 devices already. Turn them off on one first.");
        }
        Instant now = clock.instant();
        repo.upsert(owner, endpoint, body.keys().p256dh(), body.keys().auth(), now);
    }

    /** Removes the caller's own subscription for this endpoint; nothing happens if it isn't theirs or is unknown. */
    public void unsubscribe(Owner owner, String endpoint) {
        limiter.check(SUBSCRIPTIONS, key(owner));
        repo.deleteOwn(owner, endpoint);
    }

    /** B40: unlinking a student removes every device subscription they had. */
    public int deleteAllForStudent(long studentId) {
        return repo.deleteAllForStudent(studentId);
    }

    /** The retention purge: subscriptions with no successful send (or creation) since {@code before}. */
    public int purgeUnusedBefore(Instant before) {
        return repo.purgeUnusedBefore(before);
    }

    /** base64url, as {@code PushSubscription.toJSON()} gives it (padding allowed); empty when it isn't. */
    static byte[] decode(String base64url) {
        try {
            return Base64.getUrlDecoder().decode(base64url);
        } catch (IllegalArgumentException e) {
            return new byte[0];
        }
    }

    private static String key(Owner owner) {
        return (owner.staff() ? "L:" : "S:") + owner.id();
    }
}
