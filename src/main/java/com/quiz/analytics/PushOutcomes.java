package com.quiz.analytics;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * B42: push sends per minute (sent, failed), in memory, for the push-failure alert. Nothing about the person or
 * the device. A subscription that is gone (404/410) isn't a failure of the push service and isn't counted.
 */
@Component
public class PushOutcomes {

    private final ConcurrentMap<Long, AtomicLongArray> minutes = new ConcurrentHashMap<>();
    private final Clock clock;

    PushOutcomes(Clock clock) {
        this.clock = clock;
    }

    public void sent() {
        add(0);
    }

    public void failed() {
        add(1);
    }

    /** {sent, failed} in the hour before {@code now}; older minutes are dropped. */
    long[] lastHour(Instant now) {
        long current = now.getEpochSecond() / 60;
        minutes.keySet().removeIf(m -> m < current - 120);
        long sent = 0;
        long failed = 0;
        for (var entry : minutes.entrySet()) {
            if (entry.getKey() > current - 60 && entry.getKey() <= current) {
                sent += entry.getValue().get(0);
                failed += entry.getValue().get(1);
            }
        }
        return new long[] {sent, failed};
    }

    /** Tests only: as if these sends happened at {@code at}. */
    void record(Instant at, long sent, long failed) {
        AtomicLongArray m = minutes.computeIfAbsent(at.getEpochSecond() / 60, k -> new AtomicLongArray(2));
        m.addAndGet(0, sent);
        m.addAndGet(1, failed);
    }

    void clear() {
        minutes.clear();
    }

    private void add(int index) {
        minutes.computeIfAbsent(clock.instant().getEpochSecond() / 60, k -> new AtomicLongArray(2))
                .incrementAndGet(index);
    }
}
