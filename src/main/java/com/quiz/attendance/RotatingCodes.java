package com.quiz.attendance;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;

/**
 * B55: rotating check-in codes. Each lecture keeps a random secret; the code for time slot n (n = whole intervals
 * since check-in opened) is HMAC-SHA256(secret, n) written in the six-letter lecture alphabet. Nothing is stored per
 * code, the same code comes out on every server, and a code can't be worked out without the secret.
 */
final class RotatingCodes {

    /** How many intervals back a code still answers {@code code_expired} rather than {@code unknown_code}. */
    static final int EXPIRED_MEMORY = 5;

    private RotatingCodes() {
    }

    /** The slot (whole intervals since {@code opensAt}) that {@code at} falls in; never below 0. */
    static long slot(Instant opensAt, int seconds, Instant at) {
        long elapsed = Duration.between(opensAt, at).toMillis();
        return elapsed <= 0 ? 0 : elapsed / (seconds * 1000L);
    }

    /** When the code shown at {@code at} is replaced. */
    static Instant changesAt(Instant opensAt, int seconds, Instant at) {
        return opensAt.plusSeconds((slot(opensAt, seconds, at) + 1) * seconds);
    }

    static String code(String secret, long slot) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(slot).array());
            String alphabet = LectureSessionService.CODE_ALPHABET;
            StringBuilder code = new StringBuilder(6);
            // 31 letters: two bytes per letter keeps the bias under 0.05 %
            for (int i = 0; i < 6; i++) {
                int value = ((digest[2 * i] & 0xff) << 8) | (digest[2 * i + 1] & 0xff);
                code.append(alphabet.charAt(value % alphabet.length()));
            }
            return code.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is missing", e);
        }
    }

    /** The code to show at {@code at}. */
    static String current(String secret, Instant opensAt, int seconds, Instant at) {
        return code(secret, slot(opensAt, seconds, at));
    }

    /** True when {@code typed} is the code shown at {@code at} or the one just before it. */
    static boolean accepts(String secret, Instant opensAt, int seconds, Instant at, String typed) {
        long now = slot(opensAt, seconds, at);
        return typed.equals(code(secret, now)) || (now > 0 && typed.equals(code(secret, now - 1)));
    }

    /** True when {@code typed} was this lecture's code two to {@link #EXPIRED_MEMORY} intervals ago. */
    static boolean expired(String secret, Instant opensAt, int seconds, Instant at, String typed) {
        long now = slot(opensAt, seconds, at);
        for (long back = 2; back <= EXPIRED_MEMORY && now - back >= 0; back++) {
            if (typed.equals(code(secret, now - back))) {
                return true;
            }
        }
        return false;
    }
}
