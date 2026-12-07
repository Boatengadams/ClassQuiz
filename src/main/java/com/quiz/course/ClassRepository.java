package com.quiz.course;

import com.quiz.course.ClassDtos.ClassCourseRef;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/** SQL for classes, their members and courses, and the register rows a class adds (B18). */
@Repository
class ClassRepository {

    record ClassRow(long id, String name, long createdBy, String createdByName, int studentCount) {
    }

    record MemberRow(String name, String refId, String indexNumber, String addedAt) {
        @Override
        public String toString() {
            return "MemberRow[name=" + name + ", refId=***, indexNumber=" + indexNumber + "]";
        }
    }

    record OtherClass(long id, String name) {
    }

    record Candidate(String indexNumber, String name, Long classId, String className) {
    }

    record Source(String name, String refId) {
        @Override
        public String toString() {
            return "Source[name=" + name + ", refId=***]";
        }
    }

    private static final String CLASS_COLUMNS = """
            SELECT c.id, c.name, c.created_by, l.display_name,
                   (SELECT COUNT(*) FROM class_members m WHERE m.class_id = c.id) AS students
              FROM classes c JOIN lecturers l ON l.id = c.created_by """;

    private final JdbcTemplate jdbc;

    ClassRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static ClassRow classRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ClassRow(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getInt(5));
    }

    List<ClassRow> list() {
        return jdbc.query(CLASS_COLUMNS + " ORDER BY c.name, c.id", (rs, n) -> classRow(rs));
    }

    Optional<ClassRow> find(long id) {
        return jdbc.query(CLASS_COLUMNS + " WHERE c.id = ?", (rs, n) -> classRow(rs), id).stream().findFirst();
    }

    void lock(long id) {
        jdbc.query("SELECT id FROM classes WHERE id = ? FOR UPDATE", rs -> null, id);
    }

    boolean nameTaken(String name, Long exceptId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM classes WHERE name = ? AND id <> ?)", Boolean.class, name,
                exceptId == null ? -1L : exceptId));
    }

    long insert(String name, long createdBy) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("INSERT INTO classes (name, created_by) VALUES (?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, name);
            ps.setLong(2, createdBy);
            return ps;
        }, key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }

    void rename(long id, String name) {
        jdbc.update("UPDATE classes SET name = ? WHERE id = ?", name, id);
    }

    void delete(long id) {
        jdbc.update("DELETE FROM classes WHERE id = ?", id);
    }

    /** The courses of each class, by code. */
    Map<Long, List<ClassCourseRef>> courses(List<Long> classIds) {
        Map<Long, List<ClassCourseRef>> out = new HashMap<>();
        if (classIds.isEmpty()) {
            return out;
        }
        String marks = String.join(",", classIds.stream().map(id -> "?").toList());
        jdbc.query("SELECT cc.class_id, c.id, c.code, c.title FROM class_courses cc JOIN courses c ON c.id = cc.course_id "
                        + "WHERE cc.class_id IN (" + marks + ") ORDER BY c.code, c.id",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> out
                        .computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                        .add(new ClassCourseRef(String.valueOf(rs.getLong(2)), rs.getString(3), rs.getString(4))),
                classIds.toArray());
        return out;
    }

    List<Long> courseIds(long classId) {
        return jdbc.queryForList("SELECT course_id FROM class_courses WHERE class_id = ? ORDER BY course_id",
                Long.class, classId);
    }

    /** Whether the lecturer teaches any of the class's courses. */
    boolean teachesAnyCourse(long classId, long lecturerId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM class_courses cc JOIN course_lecturers cl ON cl.course_id = cc.course_id
                                WHERE cc.class_id = ? AND cl.lecturer_id = ?)""", Boolean.class, classId, lecturerId));
    }

    List<MemberRow> members(long classId) {
        return jdbc.query("SELECT name, ref_id, index_number, added_at FROM class_members WHERE class_id = ? "
                        + "ORDER BY name, index_number",
                (rs, n) -> new MemberRow(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getTimestamp(4).toInstant().toString()), classId);
    }

    Optional<MemberRow> member(long classId, String indexNumber) {
        return jdbc.query("SELECT name, ref_id, index_number, added_at FROM class_members "
                        + "WHERE class_id = ? AND index_number = ?",
                (rs, n) -> new MemberRow(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getTimestamp(4).toInstant().toString()), classId, indexNumber).stream().findFirst();
    }

    boolean refInClass(long classId, String refId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM class_members WHERE class_id = ? AND ref_id = ?)", Boolean.class,
                classId, refId));
    }

    /** The class an index number is in, if any. */
    Optional<OtherClass> classOf(String indexNumber) {
        return jdbc.query("SELECT c.id, c.name FROM class_members m JOIN classes c ON c.id = m.class_id "
                + "WHERE m.index_number = ?", (rs, n) -> new OtherClass(rs.getLong(1), rs.getString(2)), indexNumber)
                .stream().findFirst();
    }

    void insertMember(long classId, String name, String refId, String indexNumber) {
        jdbc.update("INSERT INTO class_members (class_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)",
                classId, name, refId, indexNumber);
    }

    void deleteMember(long classId, String indexNumber) {
        jdbc.update("DELETE FROM class_members WHERE class_id = ? AND index_number = ?", classId, indexNumber);
    }

    boolean assign(long classId, long courseId) {
        return jdbc.update("INSERT IGNORE INTO class_courses (class_id, course_id) VALUES (?, ?)", classId, courseId)
                == 1;
    }

    boolean unassign(long classId, long courseId) {
        return jdbc.update("DELETE FROM class_courses WHERE class_id = ? AND course_id = ?", classId, courseId) == 1;
    }

    boolean assigned(long classId, long courseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM class_courses WHERE class_id = ? AND course_id = ?)", Boolean.class,
                classId, courseId));
    }

    // ── the register rows a class adds ──

    /**
     * Puts one member on each course's register. A course whose register already has the index or the ref keeps
     * its row (INSERT IGNORE on the register's unique keys). Returns how many rows were added.
     */
    int addRowsForMember(long classId, String name, String refId, String indexNumber, List<Long> courseIds) {
        int added = 0;
        for (long course : courseIds) {
            added += jdbc.update("INSERT IGNORE INTO register_rows (course_id, name, ref_id, index_number, class_id) "
                    + "VALUES (?, ?, ?, ?, ?)", course, name, refId, indexNumber, classId);
        }
        return added;
    }

    /** Puts every member on one course's register; returns how many rows were added. */
    int addRowsForCourse(long classId, long courseId) {
        return jdbc.update("""
                INSERT IGNORE INTO register_rows (course_id, name, ref_id, index_number, class_id)
                SELECT ?, m.name, m.ref_id, m.index_number, m.class_id FROM class_members m WHERE m.class_id = ?""",
                courseId, classId);
    }

    int memberCount(long classId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM class_members WHERE class_id = ?", Integer.class,
                classId);
        return n == null ? 0 : n;
    }

    /** Index numbers on the rows the class added, optionally for one course or one student. */
    List<String> addedIndexes(long classId, Long courseId, String indexNumber) {
        List<Object> args = new ArrayList<>(List.of(classId));
        String sql = "SELECT DISTINCT index_number FROM register_rows WHERE class_id = ?" + filter(courseId,
                indexNumber, args);
        return jdbc.queryForList(sql, String.class, args.toArray());
    }

    /** Removes the rows the class added, optionally for one course or one student; returns how many. */
    int removeRows(long classId, Long courseId, String indexNumber) {
        List<Object> args = new ArrayList<>(List.of(classId));
        String sql = "DELETE FROM register_rows WHERE class_id = ?" + filter(courseId, indexNumber, args);
        return jdbc.update(sql, args.toArray());
    }

    private static String filter(Long courseId, String indexNumber, List<Object> args) {
        StringBuilder sql = new StringBuilder();
        if (courseId != null) {
            sql.append(" AND course_id = ?");
            args.add(courseId);
        }
        if (indexNumber != null) {
            sql.append(" AND index_number = ?");
            args.add(indexNumber);
        }
        return sql.toString();
    }

    // ── students already on a register ──

    /**
     * Register rows the caller can see (every course for an admin: {@code lecturerId} null), matching the name or
     * index, one per index, with the class each is in.
     */
    List<Candidate> candidates(String q, Long lecturerId, int limit) {
        List<Object> args = new ArrayList<>();
        String like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        StringBuilder sql = new StringBuilder("""
                SELECT r.index_number, MAX(r.name), MAX(m.class_id), MAX(c.name)
                  FROM register_rows r
                  LEFT JOIN class_members m ON m.index_number = r.index_number
                  LEFT JOIN classes c ON c.id = m.class_id
                 WHERE (r.name LIKE ? OR r.index_number LIKE ?)""");
        args.add(like);
        args.add(like);
        if (lecturerId != null) {
            sql.append(" AND ").append(CourseAccess.teachesClause("r.course_id"));
            args.add(lecturerId);
        }
        sql.append(" GROUP BY r.index_number ORDER BY MAX(r.name), r.index_number LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), (rs, n) -> new Candidate(rs.getString(1), rs.getString(2),
                rs.getObject(3) == null ? null : rs.getLong(3), rs.getString(4)), args.toArray());
    }

    /** The newest register row for an index that the caller can see: its name and ref (copied, never shown). */
    Optional<Source> source(String indexNumber, Long lecturerId) {
        List<Object> args = new ArrayList<>(List.of(indexNumber));
        StringBuilder sql = new StringBuilder("SELECT r.name, r.ref_id FROM register_rows r WHERE r.index_number = ?");
        if (lecturerId != null) {
            sql.append(" AND ").append(CourseAccess.teachesClause("r.course_id"));
            args.add(lecturerId);
        }
        sql.append(" ORDER BY r.updated_at DESC, r.id DESC LIMIT 1");
        return jdbc.query(sql.toString(), (rs, n) -> new Source(rs.getString(1), rs.getString(2)), args.toArray())
                .stream().findFirst();
    }
}
