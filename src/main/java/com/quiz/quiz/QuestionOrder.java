package com.quiz.quiz;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Which questions a student gets in a lap, and in which order. With randomise on: a Fisher–Yates shuffle of the
 * lap's approved question ids (in position order), driven by a {@link SplittableRandom} seeded with the first 8
 * bytes of SHA-256("runId:studentId:lap"). Then the first {@code x} (or all). Same inputs, same result.
 */
final class QuestionOrder {

    private QuestionOrder() {
    }

    static List<Long> serve(List<Long> approvedInPositionOrder, boolean randomise, Integer questionsPerStudent,
                            long runId, long studentId, int lap) {
        List<Long> ids = new ArrayList<>(approvedInPositionOrder);
        if (randomise) {
            SplittableRandom random = new SplittableRandom(seed(runId, studentId, lap));
            for (int i = ids.size() - 1; i > 0; i--) {
                int j = random.nextInt(i + 1);
                Long t = ids.get(i);
                ids.set(i, ids.get(j));
                ids.set(j, t);
            }
        }
        int x = questionsPerStudent == null ? ids.size() : Math.min(questionsPerStudent, ids.size());
        return List.copyOf(ids.subList(0, x));
    }

    static long seed(long runId, long studentId, int lap) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((runId + ":" + studentId + ":" + lap).getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(hash, 0, 8).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
