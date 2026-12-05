package com.quiz.attendance;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * Spots two students checking in to the same session from the identical raw point (latitude and longitude exactly
 * equal, before rounding): a sign that one location was copied. The raw values are kept only in memory, for
 * {@link #KEEP} (longer than any check-in window), and never stored or logged; the database keeps only the
 * 3-decimal location (Act 843). On more than one server instance, matches across instances are missed.
 */
@Component
class SamePoints {

    static final Duration KEEP = Duration.ofHours(2);

    private final Cache<String, Long> first = Caffeine.newBuilder()
            .expireAfterWrite(KEEP)
            .maximumSize(500_000)
            .build();

    /** Notes this student's raw point; returns the other student who checked in at exactly this point, if any. */
    Optional<Long> record(long sessionId, long studentId, double lat, double lng) {
        // + 0.0 turns -0.0 into 0.0, so the two zeros match
        String key = sessionId + ":" + (lat + 0.0) + ":" + (lng + 0.0);
        Long earlier = first.asMap().putIfAbsent(key, studentId);
        return earlier == null || earlier == studentId ? Optional.empty() : Optional.of(earlier);
    }
}
