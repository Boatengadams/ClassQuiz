package com.quiz.quiz;

import com.quiz.quiz.QuizDtos.PlayEvent;
import com.quiz.quiz.RunRepository.Run;
import org.springframework.http.MediaType;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Students' quiz events over SSE: {@code snapshot} at once, then {@code lap_unlocked}, {@code run_ended} and
 * {@code answers_released}, each with that student's own state. A keep-alive comment every 15 s. The stream ends
 * after {@code answers_released}, or 30 minutes after {@code run_ended}.
 */
@Service
public class PlayEvents {

    static final Duration AFTER_END = Duration.ofMinutes(30);

    private record Watcher(long studentId, SseEmitter emitter) {
    }

    private final Map<Long, List<Watcher>> watchers = new ConcurrentHashMap<>();
    private final RunRepository runs;
    private final PlayService play;
    private final Clock clock;

    public PlayEvents(RunRepository runs, PlayService play, Clock clock) {
        this.runs = runs;
        this.play = play;
        this.clock = clock;
    }

    SseEmitter watch(Run run, long studentId) {
        SseEmitter emitter = new SseEmitter(0L);
        Watcher w = new Watcher(studentId, emitter);
        List<Watcher> list = watchers.computeIfAbsent(run.id(), k -> new CopyOnWriteArrayList<>());
        list.add(w);
        Runnable drop = () -> list.remove(w);
        emitter.onCompletion(drop);
        emitter.onTimeout(drop);
        emitter.onError(e -> drop.run());
        if (!send(w, "snapshot", run) || finished(run)) {
            list.remove(w);
            emitter.complete();
        }
        return emitter;
    }

    /** Sends {@code type} to every student watching the run, each with their own state. */
    void publish(long runId, String type) {
        List<Watcher> list = watchers.get(runId);
        if (list == null || list.isEmpty()) {
            return;
        }
        Run run = runs.find(runId).orElse(null);
        if (run == null) {
            return;
        }
        boolean last = "answers_released".equals(type);
        for (Watcher w : list) {
            if (!send(w, type, run) || last) {
                list.remove(w);
                if (last) {
                    w.emitter().complete();
                }
            }
        }
    }

    @Scheduled(fixedRate = 15_000)
    void keepAlive() {
        watchers.forEach((runId, list) -> {
            if (list.isEmpty()) {
                watchers.remove(runId, list);
                return;
            }
            Run run = runs.find(runId).orElse(null);
            boolean over = run == null || finished(run);
            for (Watcher w : list) {
                boolean ok = !over && comment(w.emitter());
                if (!ok) {
                    list.remove(w);
                    w.emitter().complete();
                }
            }
        });
    }

    private boolean finished(Run run) {
        return run.answersReleased() || (run.ended() && clock.instant().isAfter(run.endedAt().plus(AFTER_END)));
    }

    private boolean send(Watcher w, String type, Run run) {
        try {
            w.emitter().send(SseEmitter.event().name(type)
                    .data(new PlayEvent(type, play.state(run, w.studentId())), MediaType.APPLICATION_JSON));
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

    void closeAll() {
        watchers.values().forEach(list -> {
            for (Watcher watcher : list) {
                comment(watcher.emitter());
                watcher.emitter().complete();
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
