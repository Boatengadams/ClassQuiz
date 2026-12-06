package com.quiz.course;

import com.quiz.course.CourseDtos.Course;
import com.quiz.course.CourseDtos.LecturerRef;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/** SQL for courses and who teaches them. */
@Repository
public class CourseRepository {

    private static final String SELECT = """
            SELECT c.id, c.code, c.title, c.description, c.term, c.venue_id, v.name AS venue_name, c.created_at,
                   (SELECT COUNT(*) FROM register_rows r WHERE r.course_id = c.id) AS student_count
            FROM courses c LEFT JOIN venues v ON v.id = c.venue_id
            """;

    private record Head(long id, String code, String title, String description, String term, Long venueId,
                        String venueName, int studentCount, Instant createdAt) {
    }

    private static final RowMapper<Head> HEAD = (rs, n) -> new Head(
            rs.getLong("id"),
            rs.getString("code"),
            rs.getString("title"),
            rs.getString("description"),
            rs.getString("term"),
            rs.getObject("venue_id", Long.class),
            rs.getString("venue_name"),
            rs.getInt("student_count"),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    public CourseRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** All courses (lecturerId null) or the ones a lecturer teaches, newest term first. */
    public List<Course> list(Long lecturerId) {
        String order = " ORDER BY c.term DESC, c.code, c.id";
        List<Head> heads = lecturerId == null
                ? jdbc.query(SELECT + order, HEAD)
                : jdbc.query(SELECT + "WHERE " + CourseAccess.teachesClause("c.id") + order, HEAD, lecturerId);
        return withLecturers(heads);
    }

    public Optional<Course> find(long id) {
        return withLecturers(jdbc.query(SELECT + "WHERE c.id = ?", HEAD, id)).stream().findFirst();
    }

    private List<Course> withLecturers(List<Head> heads) {
        if (heads.isEmpty()) {
            return List.of();
        }
        Map<Long, List<LecturerRef>> byCourse = lecturers(heads.stream().map(Head::id).toList());
        return heads.stream().map(h -> new Course(String.valueOf(h.id()), h.code(), h.title(), h.description(),
                h.term(), byCourse.getOrDefault(h.id(), List.of()),
                h.venueId() == null ? null : String.valueOf(h.venueId()), h.venueName(), h.studentCount(),
                h.createdAt())).toList();
    }

    /** Each course's lecturers, ordered by name. */
    private Map<Long, List<LecturerRef>> lecturers(Collection<Long> courseIds) {
        String marks = courseIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        Map<Long, List<LecturerRef>> out = new HashMap<>();
        jdbc.query("SELECT cl.course_id, l.id, l.display_name FROM course_lecturers cl "
                        + "JOIN lecturers l ON l.id = cl.lecturer_id WHERE cl.course_id IN (" + marks + ") "
                        + "ORDER BY l.display_name, l.id",
                rs -> {
                    out.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                            .add(new LecturerRef(String.valueOf(rs.getLong(2)), rs.getString(3)));
                }, courseIds.toArray());
        return out;
    }

    public boolean codeTermTaken(String code, String term, Long exceptId) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM courses WHERE code = ? AND term = ? AND id <> ?",
                Integer.class, code, term, exceptId == null ? -1L : exceptId);
        return n != null && n > 0;
    }

    public boolean venueExists(long venueId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM venues WHERE id = ?)",
                Boolean.class, venueId));
    }

    public long insert(String code, String title, String description, String term, Long venueId, long createdBy) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO courses (code, title, description, term, venue_id, created_by) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, code);
            ps.setString(2, title);
            ps.setString(3, description);
            ps.setString(4, term);
            if (venueId == null) {
                ps.setNull(5, Types.BIGINT);
            } else {
                ps.setLong(5, venueId);
            }
            ps.setLong(6, createdBy);
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }

    public void update(long id, String code, String title, String description, String term, Long venueId) {
        jdbc.update("UPDATE courses SET code = ?, title = ?, description = ?, term = ?, venue_id = ? WHERE id = ?",
                code, title, description, term, venueId, id);
    }

    /** Deletes the course; its register rows and lecturer rows go with it (ON DELETE CASCADE). */
    public void delete(long id) {
        jdbc.update("DELETE FROM courses WHERE id = ?", id);
    }

    // ── who teaches it ──

    public List<Long> lecturerIds(long courseId) {
        return jdbc.queryForList("SELECT lecturer_id FROM course_lecturers WHERE course_id = ? ORDER BY lecturer_id",
                Long.class, courseId);
    }

    public void addLecturer(long courseId, long lecturerId) {
        jdbc.update("INSERT IGNORE INTO course_lecturers (course_id, lecturer_id) VALUES (?, ?)", courseId,
                lecturerId);
    }

    public void removeLecturer(long courseId, long lecturerId) {
        jdbc.update("DELETE FROM course_lecturers WHERE course_id = ? AND lecturer_id = ?", courseId, lecturerId);
    }

    /** The ids among {@code ids} that are lecturer accounts (role LECTURER, so never the admin). */
    public List<Long> existingLecturers(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        String marks = ids.stream().map(id -> "?").collect(Collectors.joining(", "));
        return jdbc.queryForList("SELECT id FROM lecturers WHERE role = 'LECTURER' AND id IN (" + marks + ")",
                Long.class, ids.toArray());
    }

    /** Locks the course row, so two changes to its lecturers run one after the other. */
    public boolean lock(long courseId) {
        return !jdbc.queryForList("SELECT id FROM courses WHERE id = ? FOR UPDATE", Long.class, courseId).isEmpty();
    }
}
