package com.quiz.quiz;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.quiz.quiz.QuizDtos.OwnRank;
import com.quiz.quiz.QuizDtos.RankRow;
import com.quiz.quiz.QuizDtos.RankingSnapshot;
import com.quiz.quiz.RunRepository.Run;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Rankings, computed from the stored answers (the source of truth) and cached for a moment per run. Nothing is
 * added up in memory, so a restart or a retried answer can never count an answer twice (the B1 bug).
 * Rule: more correct first, then less total time; equal on both = shared rank.
 *
 * <p>B49: one ranking per run is shared for {@link #REFRESH}, however many answers arrive; a student's own row is
 * read fresh, so their ack always has the answers just sent. One request builds the shared ranking and the others
 * wait for it, so nobody may wait while holding a database connection: the builder needs one too, and a full pool
 * would then stand still. A caller inside a transaction therefore builds its own ranking, which isn't shared (it may
 * hold uncommitted answers).
 */
@Service
public class RankingService {

    /** Answers are accepted this long after a run ends; after it the ranking is final. */
    static final Duration GRACE = Duration.ofSeconds(15);

    /** A shared ranking is at most this old. */
    static final Duration REFRESH = Duration.ofSeconds(1);

    /** {@code name} is the register name, or null when the student's register row has been removed. */
    record Entry(long studentId, String name, String indexNumber, int correct, int total, long timeMs, int rank) {
    }

    /** The current ranking and, from lap 2 on, the ranking at the end of the previous lap (for "change"). */
    record Board(List<Entry> entries, Map<Long, Entry> byStudent, Map<Long, Integer> previousRanks) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;
    /** What a shared ranking depends on besides the answers: a new lap or the final result needs a new one. */
    private record Key(long runId, int unlockedLap, boolean isFinal) {
    }

    /**
     * Futures rather than {@code Cache.get(key, loader)}: that waits on a monitor, which on Java 21 also holds the
     * virtual thread's carrier.
     */
    private final Cache<Key, CompletableFuture<Board>> boards = Caffeine.newBuilder()
            .expireAfterWrite(REFRESH)
            .maximumSize(1_000)
            .build();

    public RankingService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Drops the run's shared ranking (after an unlock). Not for each answer: those show within {@link #REFRESH}. */
    void changed(long runId) {
        boards.asMap().keySet().removeIf(k -> k.runId() == runId);
    }

    /** The run's shared ranking, at most {@link #REFRESH} old. */
    Board board(Run run) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return build(run);
        }
        Key key = new Key(run.id(), run.unlockedLap(), isFinal(run));
        CompletableFuture<Board> mine = new CompletableFuture<>();
        CompletableFuture<Board> other = boards.asMap().putIfAbsent(key, mine);
        if (other != null) {
            try {
                return other.join();
            } catch (CompletionException e) {
                throw e.getCause() instanceof RuntimeException cause ? cause : e;
            }
        }
        try {
            Board built = build(run);
            mine.complete(built);
            return built;
        } catch (RuntimeException | Error e) {
            boards.asMap().remove(key, mine);
            mine.completeExceptionally(e);
            throw e;
        }
    }

    /** The shared ranking with this student's row as stored now. */
    private Board boardFor(Run run, long studentId) {
        Board shared = board(run);
        Entry own = load(run, null, studentId).stream().findFirst().orElse(null);
        Entry old = shared.byStudent().get(studentId);
        if (own == null || (old != null && old.correct() == own.correct() && old.total() == own.total()
                && old.timeMs() == own.timeMs())) {
            return shared;
        }
        List<Entry> rows = new ArrayList<>(shared.entries());
        rows.removeIf(e -> e.studentId() == studentId);
        rows.add(own);
        return boardOf(rank(rows), shared.previousRanks());
    }

    private Board build(Run run) {
        List<Entry> now = rank(load(run, null, null));
        Map<Long, Integer> previous = new HashMap<>();
        if (run.unlockedLap() > 1) {
            rank(load(run, run.unlockedLap(), null)).forEach(e -> previous.put(e.studentId(), e.rank()));
        }
        return boardOf(now, previous);
    }

    private static Board boardOf(List<Entry> ranked, Map<Long, Integer> previous) {
        Map<Long, Entry> byStudent = new HashMap<>();
        ranked.forEach(e -> byStudent.put(e.studentId(), e));
        return new Board(ranked, byStudent, previous);
    }

    /** Students with at least one answer; {@code beforeLap} limits to earlier laps, {@code only} to one student. */
    private List<Entry> load(Run run, Integer beforeLap, Long only) {
        String filter = (beforeLap == null ? "" : " AND lap < " + beforeLap.intValue())
                + (only == null ? "" : " AND student_id = " + only.longValue());
        return jdbc.query("""
                SELECT a.student_id, r.name, st.index_number, a.correct, a.time_ms, s.total
                FROM (SELECT student_id, SUM(correct) AS correct, SUM(time_ms) AS time_ms FROM run_answers
                      WHERE run_id = ?""" + filter + """
                       GROUP BY student_id) a
                JOIN (SELECT student_id, COUNT(*) AS total FROM served_questions WHERE run_id = ?""" + filter + """
                       GROUP BY student_id) s ON s.student_id = a.student_id
                JOIN students st ON st.id = a.student_id
                LEFT JOIN register_rows r ON r.course_id = ? AND r.index_number = st.index_number""",
                (rs, n) -> new Entry(rs.getLong("student_id"), rs.getString("name"), rs.getString("index_number"),
                        rs.getInt("correct"), rs.getInt("total"), rs.getLong("time_ms"), 0),
                run.id(), run.id(), run.courseId());
    }

    static List<Entry> rank(List<Entry> rows) {
        List<Entry> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.comparingInt(Entry::correct).reversed().thenComparingLong(Entry::timeMs)
                .thenComparingLong(Entry::studentId));
        List<Entry> ranked = new ArrayList<>(sorted.size());
        for (int i = 0; i < sorted.size(); i++) {
            Entry e = sorted.get(i);
            int rank = i + 1;
            if (i > 0) {
                Entry prev = ranked.get(i - 1);
                if (prev.correct() == e.correct() && prev.timeMs() == e.timeMs()) {
                    rank = prev.rank();
                }
            }
            ranked.add(new Entry(e.studentId(), e.name(), e.indexNumber(), e.correct(), e.total(), e.timeMs(), rank));
        }
        return ranked;
    }

    boolean isFinal(Run run) {
        return run.ended() && !clock.instant().isBefore(run.endedAt().plus(GRACE));
    }

    /** What a student sees: classmates as "First L.", their own row in full. */
    RankingSnapshot forStudent(Run run, long studentId) {
        Board board = boardFor(run, studentId);
        Entry own = board.byStudent().get(studentId);
        OwnRank ownRank = null;
        if (own != null) {
            Integer before = board.previousRanks().get(studentId);
            boolean tied = board.entries().stream().anyMatch(e -> e.rank() == own.rank()
                    && e.studentId() != studentId);
            ownRank = new OwnRank(own.rank(), own.correct(), own.total(), own.timeMs(),
                    before == null ? 0 : before - own.rank(), tied);
        }
        List<RankRow> top = board.entries().stream().limit(10).map(e -> new RankRow(e.rank(),
                displayFor(e, studentId), e.correct(), e.total(), e.timeMs(), e.studentId() == studentId)).toList();
        return new RankingSnapshot(isFinal(run) ? "final" : "provisional", board.entries().size(), ownRank, top,
                run.answersReleased());
    }

    /** A classmate as "First L." and never by index number; the student's own row in full. */
    static String displayFor(Entry e, long viewerId) {
        if (e.studentId() == viewerId) {
            return e.name() != null ? e.name() : e.indexNumber();
        }
        return e.name() != null ? shortName(e.name()) : "Student";
    }

    /** What a lecturer or admin sees: full register names (the index number when the row has been removed). */
    List<RankRow> topTenForStaff(Run run) {
        return board(run).entries().stream().limit(10).map(e -> new RankRow(e.rank(),
                e.name() != null ? e.name() : e.indexNumber(), e.correct(), e.total(), e.timeMs(), false)).toList();
    }

    /** "Kwame Asante Mensah" → "Kwame M."; a single word stays as it is. */
    static String shortName(String name) {
        String[] parts = name.strip().split("\\s+");
        if (parts.length < 2) {
            return parts[0];
        }
        return parts[0] + " " + parts[parts.length - 1].substring(0, 1).toUpperCase() + ".";
    }
}
