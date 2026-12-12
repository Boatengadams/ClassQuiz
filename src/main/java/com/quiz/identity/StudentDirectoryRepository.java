package com.quiz.identity;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * B44: SQL for the admin student directory and the student detail page. Reads attendance, quiz and audit tables
 * owned by other modules; writes nothing. Every value is a {@code ?} placeholder; the sort column and direction
 * are chosen in code from a fixed list.
 */
@Repository
public class StudentDirectoryRepository {

    /** How the list is sorted. Ties are always broken by index number, ascending. */
    public enum Sort { NAME, INDEX, ATTENDANCE }

    /** What narrows the list. Null or false means "don't filter on it". {@code like} is already LIKE-escaped. */
    public record Filters(String like, Long classId, Long courseId, boolean refConflict, boolean locked,
                          boolean alerts, Instant alertsSince) {
    }

    /** Where the previous page ended: the sort key (null for index sort) and the index number. */
    public record After(String key, String indexNumber) {
    }

    /** One list row: the student, their index and the value they were sorted by (null for index sort). */
    public record ListRow(long studentId, String indexNumber, String key) {
    }

    public record ClassRef(String id, String name) {
    }

    public record CourseAttendance(String courseId, String courseCode, String courseTitle, int held, int attended,
                                   int excused) {
    }

    public record RecentCheckIn(String lectureSessionId, String courseCode, String at, String status, String source,
                                List<String> flags) {
    }

    public record QuizResult(String runId, String courseCode, String quizTitle, String at, int correct, int total) {
    }

    public record HistoryEntry(String at, String action, String actor, String reason) {
    }

    public static final int RECENT_CHECK_INS = 20;
    public static final int HISTORY_ROWS = 50;
    public static final int QUIZ_RUNS = 100;

    /** Audit actions about a student whose target is something else, with the student's id in the details. */
    private static final List<String> ACTIONS_WITH_STUDENT_DETAIL =
            List.of("passkey.remove", "attendance.manual", "attendance.override");

    /**
     * A student's overall attendance %, for the outer row {@code s}: lectures already opened on the courses whose
     * register holds their index; present counts as attended; excused lectures are left out. Null when nothing
     * counts. One parameter: now.
     */
    private static final String PERCENT = """
            (SELECT ROUND(100 * SUM(a.status <=> 'present')
                          / NULLIF(COUNT(*) - SUM(a.status <=> 'excused'), 0), 1)
             FROM lecture_sessions ls
             LEFT JOIN attendance a ON a.lecture_session_id = ls.id AND a.student_id = s.id
             WHERE ls.opens_at <= ?
               AND ls.course_id IN (SELECT r.course_id FROM register_rows r WHERE r.index_number = s.index_number))""";

    /** The register name (first alphabetically), else the Google name, else empty. */
    private static final String NAME = """
            COALESCE((SELECT MIN(r.name) FROM register_rows r WHERE r.index_number = s.index_number),
                     s.display_name, '')""";

    /** Sorting by attendance: students with no % go last in both directions. */
    static final BigDecimal NO_PERCENT_ASC = new BigDecimal("101.0");
    static final BigDecimal NO_PERCENT_DESC = new BigDecimal("-1.0");

    private final JdbcTemplate jdbc;

    public StudentDirectoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Up to {@code limit} students matching every filter, after {@code after}, in the order asked. */
    public List<ListRow> list(Filters f, Sort sort, boolean desc, After after, int limit, Instant now) {
        List<Object> args = new ArrayList<>();
        String keyColumn = switch (sort) {
            case NAME -> NAME;
            case INDEX -> "NULL";
            case ATTENDANCE -> {
                args.add(Timestamp.from(now));
                yield "COALESCE(" + PERCENT + ", ?)";
            }
        };
        if (sort == Sort.ATTENDANCE) {
            args.add(desc ? NO_PERCENT_DESC : NO_PERCENT_ASC);
        }
        StringBuilder sql = new StringBuilder("SELECT t.id, t.index_number, t.sort_key FROM (SELECT s.id, "
                + "s.index_number, " + keyColumn + " AS sort_key FROM students s WHERE 1 = 1");
        if (f.like() != null) {
            sql.append(" AND (s.index_number LIKE ? OR s.display_name LIKE ? OR EXISTS (SELECT 1 FROM register_rows r "
                    + "WHERE r.index_number = s.index_number AND r.name LIKE ?))");
            args.add(f.like() + "%");
            args.add("%" + f.like() + "%");
            args.add("%" + f.like() + "%");
        }
        if (f.classId() != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM class_members m WHERE m.index_number = s.index_number "
                    + "AND m.class_id = ?)");
            args.add(f.classId());
        }
        if (f.courseId() != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM register_rows r WHERE r.index_number = s.index_number "
                    + "AND r.course_id = ?)");
            args.add(f.courseId());
        }
        if (f.refConflict()) {
            sql.append(" AND (SELECT COUNT(DISTINCT LOWER(TRIM(r.ref_id))) FROM register_rows r "
                    + "WHERE r.index_number = s.index_number) > 1");
        }
        if (f.locked()) {
            sql.append(" AND EXISTS (SELECT 1 FROM link_failures lf WHERE lf.index_number = s.index_number "
                    + "AND lf.failures >= ?)");
            args.add(LinkService.LOCK_AFTER);
        }
        if (f.alerts()) {
            sql.append(" AND (SELECT COUNT(*) FROM link_attempts la WHERE la.index_number = s.index_number "
                    + "AND la.created_at > ?) >= ?");
            args.add(Timestamp.from(f.alertsSince()));
            args.add(LinkService.ALERT_AFTER);
        }
        sql.append(") t");
        if (after != null) {
            if (sort == Sort.INDEX) {
                sql.append(desc ? " WHERE t.index_number < ?" : " WHERE t.index_number > ?");
                args.add(after.indexNumber());
            } else {
                Object key = sort == Sort.ATTENDANCE ? new BigDecimal(after.key()) : after.key();
                sql.append(desc ? " WHERE (t.sort_key < ?" : " WHERE (t.sort_key > ?")
                        .append(" OR (t.sort_key = ? AND t.index_number > ?))");
                args.add(key);
                args.add(key);
                args.add(after.indexNumber());
            }
        }
        String dir = desc ? " DESC" : " ASC";
        sql.append(sort == Sort.INDEX ? " ORDER BY t.index_number" + dir
                : " ORDER BY t.sort_key" + dir + ", t.index_number ASC");
        sql.append(" LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), (rs, n) -> new ListRow(rs.getLong("id"), rs.getString("index_number"),
                keyText(rs.getObject("sort_key"))), args.toArray());
    }

    private static String keyText(Object key) {
        if (key == null) {
            return null;
        }
        return key instanceof BigDecimal d ? d.setScale(1, java.math.RoundingMode.HALF_UP).toPlainString()
                : key.toString();
    }

    /** The student's overall attendance %, or null when no lecture counts. */
    public BigDecimal attendancePercent(long studentId, Instant now) {
        List<BigDecimal> rows = jdbc.queryForList("SELECT " + PERCENT + " FROM students s WHERE s.id = ?",
                BigDecimal.class, Timestamp.from(now), studentId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public List<ClassRef> classes(String indexNumber) {
        return jdbc.query("""
                SELECT c.id, c.name FROM class_members m JOIN classes c ON c.id = m.class_id
                WHERE m.index_number = ? ORDER BY c.name, c.id""",
                (rs, n) -> new ClassRef(String.valueOf(rs.getLong("id")), rs.getString("name")), indexNumber);
    }

    public int notificationDevices(long studentId) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM push_subscriptions WHERE owner_role = 'STUDENT' AND owner_id = ?",
                Integer.class, studentId);
        return n == null ? 0 : n;
    }

    /** Per course whose register holds the index: lectures opened so far, attended (present) and excused. */
    public List<CourseAttendance> attendance(long studentId, String indexNumber, Instant now) {
        Timestamp at = Timestamp.from(now);
        return jdbc.query("""
                SELECT c.id, c.code, c.title,
                  (SELECT COUNT(*) FROM lecture_sessions ls WHERE ls.course_id = c.id AND ls.opens_at <= ?) AS held,
                  (SELECT COUNT(*) FROM attendance a JOIN lecture_sessions ls ON ls.id = a.lecture_session_id
                   WHERE ls.course_id = c.id AND ls.opens_at <= ? AND a.student_id = ? AND a.status = 'present')
                    AS attended,
                  (SELECT COUNT(*) FROM attendance a JOIN lecture_sessions ls ON ls.id = a.lecture_session_id
                   WHERE ls.course_id = c.id AND ls.opens_at <= ? AND a.student_id = ? AND a.status = 'excused')
                    AS excused
                FROM courses c
                WHERE c.id IN (SELECT r.course_id FROM register_rows r WHERE r.index_number = ?)
                ORDER BY c.code, c.id""",
                (rs, n) -> new CourseAttendance(String.valueOf(rs.getLong("id")), rs.getString("code"),
                        rs.getString("title"), rs.getInt("held"), rs.getInt("attended"), rs.getInt("excused")),
                at, at, studentId, at, studentId, indexNumber);
    }

    /** The newest {@value #RECENT_CHECK_INS} attendance records (check-ins and manual marks). */
    public List<RecentCheckIn> recentCheckIns(long studentId) {
        return jdbc.query("""
                SELECT a.lecture_session_id, c.code, a.created_at, a.status, a.source, a.flags
                FROM attendance a
                JOIN lecture_sessions ls ON ls.id = a.lecture_session_id
                JOIN courses c ON c.id = ls.course_id
                WHERE a.student_id = ?
                ORDER BY a.created_at DESC, a.id DESC
                LIMIT ?""",
                (rs, n) -> new RecentCheckIn(String.valueOf(rs.getLong("lecture_session_id")), rs.getString("code"),
                        rs.getTimestamp("created_at").toInstant().toString(), rs.getString("status"),
                        rs.getString("source"), flags(rs.getString("flags"))),
                studentId, RECENT_CHECK_INS);
    }

    private static List<String> flags(String set) {
        return set == null || set.isEmpty() ? List.of() : Arrays.asList(set.split(","));
    }

    /**
     * The newest {@value #QUIZ_RUNS} quiz runs the student was served, scored on the questions they were served
     * only.
     */
    public List<QuizResult> quizResults(long studentId) {
        return jdbc.query("""
                SELECT q.id, c.code, z.title, q.created_at,
                  (SELECT COUNT(*) FROM run_answers ra WHERE ra.run_id = q.id AND ra.student_id = ? AND ra.correct)
                    AS correct,
                  (SELECT COUNT(*) FROM served_questions sq WHERE sq.run_id = q.id AND sq.student_id = ?) AS total
                FROM quiz_runs q
                JOIN quizzes z ON z.id = q.quiz_id
                JOIN lecture_sessions ls ON ls.id = q.lecture_session_id
                JOIN courses c ON c.id = ls.course_id
                WHERE q.id IN (SELECT sl.run_id FROM served_laps sl WHERE sl.student_id = ?)
                ORDER BY q.created_at DESC, q.id DESC
                LIMIT ?""",
                (rs, n) -> new QuizResult(String.valueOf(rs.getLong("id")), rs.getString("code"),
                        rs.getString("title"), rs.getTimestamp("created_at").toInstant().toString(),
                        rs.getInt("correct"), rs.getInt("total")),
                studentId, studentId, studentId, QUIZ_RUNS);
    }

    /**
     * The newest {@value #HISTORY_ROWS} staff and system actions on this student: rows targeting the student, and
     * passkey removals and attendance marks naming them in their details. The student's own actions are left out.
     * The actor is the staff member's name, or SYSTEM.
     */
    public List<HistoryEntry> history(long studentId) {
        String marks = String.join(",", java.util.Collections.nCopies(ACTIONS_WITH_STUDENT_DETAIL.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add("student:" + studentId);
        args.add(HISTORY_ROWS);
        args.addAll(ACTIONS_WITH_STUDENT_DETAIL);
        args.add(String.valueOf(studentId));
        args.add(HISTORY_ROWS);
        args.add(HISTORY_ROWS);
        return jdbc.query("""
                SELECT h.created_at, h.action, h.actor_type, h.reason, l.display_name
                FROM (
                  (SELECT a.id, a.created_at, a.action, a.actor_type, a.actor_id, a.reason FROM audit_log a
                   WHERE a.target = ? AND a.actor_type IN ('LECTURER', 'ADMIN', 'SYSTEM')
                   ORDER BY a.created_at DESC, a.id DESC LIMIT ?)
                  UNION ALL
                  (SELECT a.id, a.created_at, a.action, a.actor_type, a.actor_id, a.reason FROM audit_log a
                   WHERE a.action IN (%s) AND JSON_VALUE(a.details, '$.studentId') = ?
                     AND a.actor_type IN ('LECTURER', 'ADMIN', 'SYSTEM')
                   ORDER BY a.created_at DESC, a.id DESC LIMIT ?)
                ) h
                LEFT JOIN lecturers l ON h.actor_type IN ('LECTURER', 'ADMIN') AND l.id = h.actor_id
                ORDER BY h.created_at DESC, h.id DESC
                LIMIT ?""".formatted(marks),
                (rs, n) -> new HistoryEntry(rs.getTimestamp("created_at").toInstant().toString(),
                        rs.getString("action"), actor(rs.getString("actor_type"), rs.getString("display_name")),
                        rs.getString("reason")),
                args.toArray());
    }

    private static String actor(String type, String name) {
        if ("SYSTEM".equals(type)) {
            return "SYSTEM";
        }
        return name == null ? "Former staff member" : name;
    }
}
