package com.quiz.attendance;

import com.quiz.attendance.AttendanceDtos.LectureLive;
import com.quiz.attendance.AttendanceDtos.LectureSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The lecturer's live view: a {@code snapshot} event at once and then every 2.5 s, a keep-alive comment every
 * 15 s, and a last snapshot when check-in is closed and the quiz (if any) has ended.
 */
@Service
public class LectureLiveService {

    static final long TICK_MS = 2_500;
    static final int KEEPALIVE_TICKS = 6;   // 6 × 2.5 s = 15 s
    static final int MAX_FLAGS = 100;

    private static final Logger log = LoggerFactory.getLogger(LectureLiveService.class);

    private final LectureSessionService sessions;
    private final AttendanceRepository attendance;
    private final LectureQuizzes quizzes;
    private final Map<Long, List<SseEmitter>> watchers = new ConcurrentHashMap<>();
    private final AtomicLong ticks = new AtomicLong();

    public LectureLiveService(LectureSessionService sessions, AttendanceRepository attendance,
                              LectureQuizzes quizzes) {
        this.sessions = sessions;
        this.attendance = attendance;
        this.quizzes = quizzes;
    }

    public SseEmitter watch(long lectureSessionId) {
        SseEmitter emitter = new SseEmitter(0L);
        List<SseEmitter> list = watchers.computeIfAbsent(lectureSessionId, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        Runnable drop = () -> list.remove(emitter);
        emitter.onCompletion(drop);
        emitter.onTimeout(drop);
        emitter.onError(e -> drop.run());
        Frame frame = snapshot(lectureSessionId);
        if (!send(emitter, frame.live()) || frame.done()) {
            list.remove(emitter);
            emitter.complete();
        }
        return emitter;
    }

    @Scheduled(fixedRate = TICK_MS)
    void tick() {
        boolean keepAlive = ticks.incrementAndGet() % KEEPALIVE_TICKS == 0;
        watchers.forEach((id, list) -> {
            if (list.isEmpty()) {
                watchers.remove(id, list);
                return;
            }
            Frame frame;
            try {
                frame = snapshot(id);
            } catch (RuntimeException e) {
                log.warn("live snapshot failed for lecture session {}", id, e);
                return;
            }
            boolean done = frame.done();
            for (SseEmitter emitter : list) {
                boolean ok = send(emitter, frame.live());
                if (ok && keepAlive && !done) {
                    ok = comment(emitter);
                }
                if (!ok || done) {
                    list.remove(emitter);
                    if (done) {
                        emitter.complete();
                    }
                }
            }
        });
    }

    /** One snapshot, and whether the stream ends after it (check-in closed and the quiz, if any, ended). */
    record Frame(LectureLive live, boolean done) {
    }

    Frame snapshot(long id) {
        LectureSession s = sessions.view(id);
        Long runId = s.runId() == null ? null : Long.valueOf(s.runId());
        LectureLive live = new LectureLive(s.id(), s.status(), s.code(), s.codeChangesAt(), s.closesAt(), s.checkedIn(),
                s.registerSize(), s.flagged(), attendance.refused(id), attendance.flagged(id, MAX_FLAGS),
                quizzes.live(runId));
        return new Frame(live, "closed".equals(s.status()) && (runId == null || quizzes.ended(runId)));
    }

    private static boolean send(SseEmitter emitter, LectureLive live) {
        try {
            emitter.send(SseEmitter.event().name("snapshot").data(live, MediaType.APPLICATION_JSON));
            return true;
        } catch (IOException | IllegalStateException e) {
            return false;
        }
    }

    private static boolean comment(SseEmitter emitter) {
        try {
            emitter.send(SseEmitter.event().comment("keep-alive"));
            return true;
        } catch (IOException | IllegalStateException e) {
            return false;
        }
    }

    int watching(long id) {
        List<SseEmitter> list = watchers.get(id);
        return list == null ? 0 : list.size();
    }

    public void closeAll() {
        watchers.values().forEach(list -> {
            for (SseEmitter emitter : list) {
                comment(emitter);
                emitter.complete();
            }
            list.clear();
        });
        watchers.clear();
    }

    int watcherCount() {
        return watchers.values().stream().mapToInt(List::size).sum();
    }

    @EventListener(ContextClosedEvent.class)
    void onContextClosed(ContextClosedEvent event) {
        closeAll();
    }
}
