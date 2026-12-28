package com.quiz.quiz;

import com.quiz.quiz.QuizDtos.LapBundle;
import com.quiz.quiz.QuizDtos.ServedQuestion;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

/**
 * B57: locks and opens a student's lap bundle. A lap's key is HKDF-SHA256 of {@code JWT_SECRET} (owner's
 * decision, 28 Dec 2026: no stored keys, no new secret), under its own salt so it can never be a token signature,
 * for one run, one student and one lap, and bound to a hash of exactly those questions: a bundle that no longer
 * matches what the student is served can't be opened, and the phone then fetches the lap instead.
 *
 * <p>Keys are derived again on each call and never stored or logged. Nothing here has a logger, and the key never
 * goes into a string that is written anywhere but the response.
 */
@Component
class LapKeys {

    /** HKDF-Extract salt; a new version label changes every key. */
    private static final byte[] SALT = "classquiz/lap-bundles/v1".getBytes(StandardCharsets.UTF_8);
    static final int IV_BYTES = 12;
    static final int TAG_BITS = 128;

    private final byte[] prk;
    private final SecureRandom random = new SecureRandom();
    /** Its own mapper, so the bytes that are hashed never change with the app's JSON settings. */
    private final ObjectMapper json = JsonMapper.builder().build();

    LapKeys(@Value("${app.jwt.secret}") String secret) {
        this.prk = hmac(SALT, secret.getBytes(StandardCharsets.UTF_8));
    }

    /** What a bundle holds: the JSON array of the lap's questions, in the student's order. */
    byte[] plaintext(List<ServedQuestion> questions) {
        return json.writeValueAsBytes(questions);
    }

    /** HKDF-Expand to 32 bytes: one HMAC block over the info and the counter byte. */
    byte[] key(long runId, long studentId, int lap, byte[] plaintext) {
        byte[] label = ("lap|" + runId + "|" + studentId + "|" + lap + "|").getBytes(StandardCharsets.UTF_8);
        byte[] digest = sha256(plaintext);
        byte[] info = new byte[label.length + digest.length + 1];
        System.arraycopy(label, 0, info, 0, label.length);
        System.arraycopy(digest, 0, info, label.length, digest.length);
        info[info.length - 1] = 1;
        return hmac(prk, info);
    }

    /** The key for these questions, as the contract's base64url string. */
    String keyFor(long runId, long studentId, int lap, List<ServedQuestion> questions) {
        return b64(key(runId, studentId, lap, plaintext(questions)));
    }

    /** One locked lap: AES-256-GCM with a fresh 12-byte IV; {@code data} carries the 16-byte tag at its end. */
    LapBundle seal(long runId, long studentId, int lap, List<ServedQuestion> questions) {
        byte[] plaintext = plaintext(questions);
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key(runId, studentId, lap, plaintext), "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            return new LapBundle(lap, b64(iv), b64(cipher.doFinal(plaintext)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM is not available", e);
        }
    }

    static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] hmac(byte[] key, byte[] message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(message);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    @Override
    public String toString() {
        return "LapKeys";   // never the derived secret
    }
}
