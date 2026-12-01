package com.quiz;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Pushes one combined update to each lecturer dashboard every 2.5 seconds (not one per answer). */
@Service
public class LiveStreamService {

    private final Map<String, List<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final QuizRepository repo;
    private final RankingService ranking;

    public LiveStreamService(QuizRepository repo, RankingService ranking) {
        this.repo = repo;
        this.ranking = ranking;
    }

    public SseEmitter subscribe(String pin) {
        SseEmitter emitter = new SseEmitter(0L);
        List<SseEmitter> list = emitters.computeIfAbsent(pin, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        Runnable remove = () -> list.remove(emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        try {
            Map<String, Object> first = snapshot(pin);
            if (first != null) emitter.send(first);
        } catch (Exception ignored) {
            // the next scheduled push will retry
        }
        return emitter;
    }

    @Scheduled(fixedDelay = 2500)
    public void push() {
        emitters.forEach((pin, list) -> {
            if (list.isEmpty()) return;
            Map<String, Object> snap = snapshot(pin);
            if (snap == null) return;
            for (SseEmitter em : list) {
                try {
                    em.send(snap);
                } catch (Exception e) {
                    list.remove(em);
                }
            }
        });
    }

    /** Also exposed as a plain GET so you can test without a stream. */
    public Map<String, Object> snapshot(String pin) {
        QuizRepository.Session s = repo.findSession(pin).orElse(null);
        if (s == null) return null;

        List<RankingService.Entry> ranked = ranking.ranking(s.id());

        List<Map<String, Object>> questions = new java.util.ArrayList<>();
        for (Map<String, Object> r : repo.questionStats(s.id())) {
            long answered = num(r.get("answered"));
            long correct = num(r.get("correct_count"));
            double pct = answered == 0 ? 0 : Math.round(1000.0 * correct / answered) / 10.0;

            Map<String, Object> counts = new LinkedHashMap<>();
            counts.put("A", num(r.get("opt_a")));
            counts.put("B", num(r.get("opt_b")));
            counts.put("C", num(r.get("opt_c")));
            counts.put("D", num(r.get("opt_d")));

            Map<String, Object> q = new LinkedHashMap<>();
            q.put("questionId", num(r.get("question_id")));
            q.put("percentCorrect", pct);
            q.put("optionCounts", counts);
            q.put("avgTimeMs", r.get("avg_time") == null ? 0 : Math.round(((Number) r.get("avg_time")).doubleValue()));
            q.put("timedOut", num(r.get("timed_out")));
            q.put("flag", pct < 40 ? "needs_reteaching" : pct > 85 ? "strong" : "none");
            questions.add(q);
        }

        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("status", s.status());
        snap.put("participants", repo.countParticipants(s.id()));
        snap.put("reported", ranked.size());
        snap.put("ranking", ranking.top(ranked, 20));
        snap.put("questions", questions);
        return snap;
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }
}
