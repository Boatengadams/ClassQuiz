package com.quiz.push;

import com.quiz.analytics.PushOutcomes;
import com.quiz.push.PushRepository.Subscription;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * The four push events (B40). Each call returns at once: the work starts after the caller's transaction commits
 * (or right away outside one) on a virtual thread, so a lecturer's request never waits for a push service. At most
 * 500 messages are in flight across all events. With push off, nothing is looked up or sent.
 *
 * <p>Payloads are JSON {@code {kind, title, body, url, tag}}: the course code, the event, and the app path to
 * open. Never scores, ranks or names; a lock screen may show them.
 */
@Service
public class PushNotifier {

    /** The JSON the service worker receives. */
    record Payload(String kind, String title, String body, String url, String tag) {
    }

    static final int MAX_IN_FLIGHT = 500;
    static final String STUDENT_PATH = "/";
    static final String LECTURER_PATH = "/lecturer/sessions";
    static final String HEALTH_PATH = "/admin/health";
    private static final Logger log = LoggerFactory.getLogger(PushNotifier.class);

    private final PushKeys keys;
    private final PushRepository repo;
    private final PushSender sender;
    private final ObjectMapper json;
    private final PushOutcomes outcomes;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore permits = new Semaphore(MAX_IN_FLIGHT);
    private final AtomicInteger busy = new AtomicInteger();

    PushNotifier(PushKeys keys, PushRepository repo, PushSender sender, ObjectMapper json, PushOutcomes outcomes) {
        this.outcomes = outcomes;
        this.keys = keys;
        this.repo = repo;
        this.sender = sender;
        this.json = json;
    }

    /** A lecture opened: students on the course's register. */
    public void checkInOpened(long lectureSessionId) {
        later(() -> repo.lecture(lectureSessionId).map(l -> new Batch(repo.registerOf(l.courseId()),
                new Payload("checkin_opened", l.courseCode(), "Check-in is open in " + l.venueName(), STUDENT_PATH,
                        "checkin-" + lectureSessionId), true)));
    }

    /** A lap opened (by the lecturer or the autopilot): students checked in to the lecture. */
    public void lapOpened(long runId, int lap) {
        later(() -> repo.lectureOfRun(runId).flatMap(ls -> repo.lecture(ls).map(l -> new Batch(repo.checkedIn(ls),
                new Payload("lap_opened", l.courseCode(), "Lap " + lap + " is open", STUDENT_PATH, "lap-" + runId),
                true))));
    }

    /** The quiz ended or its answers were released: students who were served questions in it. */
    public void resultsReady(long runId) {
        later(() -> repo.lectureOfRun(runId).flatMap(ls -> repo.lecture(ls).map(l -> new Batch(repo.servedIn(runId),
                new Payload("results_ready", l.courseCode(), "Your results are ready", STUDENT_PATH,
                        "results-" + runId), false))));
    }

    /** Check-in closed (by the lecturer or its window ended): the course's lecturers get the counts. */
    void lectureSummary(long lectureSessionId) {
        later(() -> repo.lecture(lectureSessionId).map(l -> {
            int[] counts = repo.attendanceCounts(lectureSessionId);
            return new Batch(repo.lecturersOf(l.courseId()), new Payload("lecture_summary", l.courseCode(),
                    counts[0] + " checked in, " + counts[1] + " flagged", LECTURER_PATH,
                    "summary-" + lectureSessionId), false);
        }));
    }

    /** B42: a System health alert, to the admins' devices (counts and codes only; the rule is the tag). */
    public void systemAlert(String rule, String message) {
        later(() -> Optional.of(new Batch(repo.admins(), new Payload("system_alert", "System health", message,
                HEALTH_PATH, "alert-" + rule), true)));
    }

    boolean enabled() {
        return keys.enabled();
    }

    /** Events still being worked on (tests wait for 0). */
    int busy() {
        return busy.get();
    }

    private record Batch(List<Subscription> to, Payload payload, boolean urgent) {
    }

    private void later(Supplier<Optional<Batch>> work) {
        if (!keys.enabled()) {
            return;
        }
        Runnable start = () -> {
            busy.incrementAndGet();
            try {
                executor.execute(() -> {
                    try {
                        work.get().ifPresent(this::fanOut);
                    } catch (RuntimeException e) {
                        log.warn("push event failed: {}", e.getClass().getSimpleName());
                    } finally {
                        busy.decrementAndGet();
                    }
                });
            } catch (RuntimeException e) {   // shutting down
                busy.decrementAndGet();
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    start.run();
                }
            });
        } else {
            start.run();
        }
    }

    private void fanOut(Batch batch) {
        if (batch.to().isEmpty()) {
            return;
        }
        Payload p = batch.payload();
        byte[] body = json.writeValueAsBytes(new Payload(p.kind(), cut(p.title(), 60), cut(p.body(), 120), p.url(),
                p.tag()));
        for (Subscription sub : batch.to()) {
            try {
                permits.acquire();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            busy.incrementAndGet();
            try {
                executor.execute(() -> {
                    try {
                        // B42: counted for the push-failure alert (a gone subscription isn't a failure)
                        switch (sender.send(sub, body, p.kind(), batch.urgent())) {
                            case SENT -> outcomes.sent();
                            case FAILED -> outcomes.failed();
                            case GONE -> { }
                        }
                    } catch (RuntimeException e) {
                        log.warn("push {} failed: {}", p.kind(), e.getClass().getSimpleName());
                    } finally {
                        permits.release();
                        busy.decrementAndGet();
                    }
                });
            } catch (RuntimeException e) {   // shutting down
                permits.release();
                busy.decrementAndGet();
                return;
            }
        }
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    @PreDestroy
    void stop() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
            executor.shutdownNow();
        }
    }
}
