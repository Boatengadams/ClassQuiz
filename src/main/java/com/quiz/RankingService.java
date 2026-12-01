package com.quiz;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps totals per session in memory and builds ranking snapshots.
 * Rebuilds from the database the first time a session is touched after a restart.
 * Rule: more correct first, then lower total time, equal on both = shared rank.
 */
@Service
public class RankingService {

    public record Entry(long id, String name, int correct, long timeMs, int rank) {}

    private static class Totals {
        final long id;
        final String name;
        int correct;
        long timeMs;
        Totals(long id, String name) { this.id = id; this.name = name; }
    }

    private final Map<Long, Map<Long, Totals>> sessions = new ConcurrentHashMap<>();
    private final QuizRepository repo;

    public RankingService(QuizRepository repo) {
        this.repo = repo;
    }

    private Map<Long, Totals> load(long sessionId) {
        return sessions.computeIfAbsent(sessionId, sid -> {
            Map<Long, Totals> m = new ConcurrentHashMap<>();
            for (QuizRepository.ScoreRow r : repo.loadScores(sid)) {
                Totals t = new Totals(r.participantId(), r.name());
                t.correct = r.correct();
                t.timeMs = r.totalTimeMs();
                m.put(r.participantId(), t);
            }
            return m;
        });
    }

    /** Call only for a newly inserted answer, so a retry never counts twice. */
    public void add(long sessionId, long participantId, String name, boolean correct, int timeMs) {
        Totals t = load(sessionId).computeIfAbsent(participantId, k -> new Totals(participantId, name));
        synchronized (t) {
            if (correct) t.correct++;
            t.timeMs += timeMs;
        }
    }

    public List<Entry> ranking(long sessionId) {
        List<Entry> list = new ArrayList<>();
        for (Totals t : load(sessionId).values()) {
            synchronized (t) {
                list.add(new Entry(t.id, t.name, t.correct, t.timeMs, 0));
            }
        }
        list.sort(Comparator.comparingInt(Entry::correct).reversed().thenComparingLong(Entry::timeMs));

        List<Entry> ranked = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Entry e = list.get(i);
            int rank = i + 1;
            if (i > 0) {
                Entry prev = list.get(i - 1);
                if (prev.correct() == e.correct() && prev.timeMs() == e.timeMs()) {
                    rank = ranked.get(i - 1).rank();
                }
            }
            ranked.add(new Entry(e.id(), e.name(), e.correct(), e.timeMs(), rank));
        }
        return ranked;
    }

    public Entry find(List<Entry> ranked, long participantId) {
        for (Entry e : ranked) {
            if (e.id() == participantId) return e;
        }
        return null;
    }

    public List<Dto.RankRow> top(List<Entry> ranked, int n) {
        List<Dto.RankRow> rows = new ArrayList<>();
        for (int i = 0; i < Math.min(n, ranked.size()); i++) {
            Entry e = ranked.get(i);
            rows.add(new Dto.RankRow(e.rank(), e.name(), e.correct(), e.timeMs()));
        }
        return rows;
    }
}
