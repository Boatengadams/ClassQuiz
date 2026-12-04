package com.quiz.course;

import com.quiz.course.CourseDtos.Course;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** SQL for courses. */
@Repository
public class CourseRepository {

    private static final String SELECT = """
            SELECT c.id, c.code, c.title, c.description, c.term, c.lecturer_id, l.display_name, c.created_at,
                   (SELECT COUNT(*) FROM register_rows r WHERE r.course_id = c.id) AS student_count
            FROM courses c JOIN lecturers l ON l.id = c.lecturer_id
            """;

    private static final RowMapper<Course> MAPPER = (rs, n) -> new Course(
            String.valueOf(rs.getLong("id")),
            rs.getString("code"),
            rs.getString("title"),
            rs.getString("description"),
            rs.getString("term"),
            String.valueOf(rs.getLong("lecturer_id")),
            rs.getString("display_name"),
            rs.getInt("student_count"),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    public CourseRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** All courses (lecturerId null) or one lecturer's, newest term first. */
    public List<Course> list(Long lecturerId) {
        String order = " ORDER BY c.term DESC, c.code, c.id";
        return lecturerId == null
                ? jdbc.query(SELECT + order, MAPPER)
                : jdbc.query(SELECT + "WHERE c.lecturer_id = ?" + order, MAPPER, lecturerId);
    }

    public Optional<Course> find(long id) {
        return jdbc.query(SELECT + "WHERE c.id = ?", MAPPER, id).stream().findFirst();
    }

    public boolean codeTermTaken(String code, String term, Long exceptId) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM courses WHERE code = ? AND term = ? AND id <> ?",
                Integer.class, code, term, exceptId == null ? -1L : exceptId);
        return n != null && n > 0;
    }

    public long insert(String code, String title, String description, String term, long lecturerId) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO courses (code, title, description, term, lecturer_id) VALUES (?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, code);
            ps.setString(2, title);
            ps.setString(3, description);
            ps.setString(4, term);
            ps.setLong(5, lecturerId);
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }

    public void update(long id, String code, String title, String description, String term) {
        jdbc.update("UPDATE courses SET code = ?, title = ?, description = ?, term = ? WHERE id = ?",
                code, title, description, term, id);
    }

    /** Deletes the course; its register rows go with it (ON DELETE CASCADE). */
    public void delete(long id) {
        jdbc.update("DELETE FROM courses WHERE id = ?", id);
    }
}
