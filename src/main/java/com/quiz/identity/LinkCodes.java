package com.quiz.identity;

import com.quiz.common.Tokens;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;

/** B47: the one-time link code's format. 8 characters with no look-alikes (no 0/O, 1/I/L): about 40 bits. */
final class LinkCodes {

    static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    static final int LENGTH = 8;
    static final Duration TTL = Duration.ofHours(24);
    private static final SecureRandom RANDOM = new SecureRandom();

    private LinkCodes() {
    }

    static String generate() {
        StringBuilder code = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }

    /** What the student typed, as issued: upper case, without spaces or '-'. */
    static String normalise(String typed) {
        return typed == null ? "" : typed.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    /** The stored form. Hashing the normalised text means "abcd-efgh" and "ABCDEFGH" match the same code. */
    static String hash(String typed) {
        return Tokens.sha256(normalise(typed));
    }
}
