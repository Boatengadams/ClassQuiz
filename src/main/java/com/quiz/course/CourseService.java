package com.quiz.course;

import com.quiz.ai.PlainText;
import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.course.CourseDtos.Course;
import com.quiz.course.CourseDtos.CourseInput;
import com.quiz.course.CourseDtos.CourseLecturers;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Courses: a lecturer manages the ones they teach (B14: several lecturers per course), an admin manages all and
 * decides who teaches what. A course the caller doesn't teach is "not found".
 */
@Service
public class CourseService {

    private final CourseRepository courses;
    private final CourseUsage usage;
    private final AuditService audit;
    private final CourseAccess access;

    public CourseService(CourseRepository courses, CourseUsage usage, AuditService audit, CourseAccess access) {
        this.courses = courses;
        this.usage = usage;
        this.audit = audit;
        this.access = access;
    }

    public List<Course> list(Caller caller) {
        return courses.list(caller.admin() ? null : caller.id());
    }

    /** The course if the caller manages it, else 404 {@code course_not_found} (no hint that it exists). */
    public Course get(Caller caller, String courseId) {
        long id = parseId(courseId);
        Course course = courses.find(id).orElseThrow(CourseService::notFound);
        if (!access.canManage(caller.admin(), caller.id(), id)) {
            throw notFound();
        }
        return course;
    }

    @Transactional
    public Course create(Caller caller, CourseInput in) {
        Clean c = clean(in);
        if (courses.codeTermTaken(c.code, c.term, null)) {
            throw exists();
        }
        long id;
        try {
            id = courses.insert(c.code, c.title, c.description, c.term, c.venueId, caller.id());
        } catch (DuplicateKeyException race) {
            throw exists();
        }
        if (!caller.admin()) {
            courses.addLecturer(id, caller.id());
        }
        audit.record(caller.actor(), "course.create", "course:" + id, null, Map.of("code", c.code, "term", c.term));
        return courses.find(id).orElseThrow();
    }

    @Transactional
    public Course update(Caller caller, String courseId, CourseInput in) {
        Course old = get(caller, courseId);
        long id = Long.parseLong(old.id());
        Clean c = clean(in);
        if (courses.codeTermTaken(c.code, c.term, id)) {
            throw exists();
        }
        try {
            courses.update(id, c.code, c.title, c.description, c.term, c.venueId);
        } catch (DuplicateKeyException race) {
            throw exists();
        }
        Map<String, Object> details = new HashMap<>();
        details.put("code", c.code);
        details.put("term", c.term);
        details.put("previousCode", old.code());
        details.put("previousTerm", old.term());
        audit.record(caller.actor(), "course.update", "course:" + id, null, details);
        return courses.find(id).orElseThrow();
    }

    /** Admin only (checked in the controller): replaces who teaches the course. */
    @Transactional
    public Course setLecturers(Caller caller, String courseId, CourseLecturers in) {
        long id = parseId(courseId);
        if (!courses.lock(id)) {
            throw notFound();
        }
        Set<Long> wanted = new LinkedHashSet<>();
        for (String raw : in.lecturerIds()) {
            wanted.add(lecturerId(raw));
        }
        if (courses.existingLecturers(wanted).size() != wanted.size()) {
            throw lecturerNotFound();
        }
        List<Long> before = courses.lecturerIds(id);
        List<Long> added = new ArrayList<>();
        List<Long> removed = new ArrayList<>();
        for (long lecturer : wanted) {
            if (!before.contains(lecturer)) {
                courses.addLecturer(id, lecturer);
                added.add(lecturer);
            }
        }
        for (long lecturer : before) {
            if (!wanted.contains(lecturer)) {
                courses.removeLecturer(id, lecturer);
                removed.add(lecturer);
            }
        }
        if (!added.isEmpty() || !removed.isEmpty()) {
            audit.record(caller.actor(), "course.lecturers", "course:" + id, null,
                    Map.of("added", added.stream().map(String::valueOf).toList(),
                            "removed", removed.stream().map(String::valueOf).toList()));
        }
        return courses.find(id).orElseThrow();
    }

    @Transactional
    public void delete(Caller caller, String courseId) {
        Course course = get(caller, courseId);
        long id = Long.parseLong(course.id());
        if (usage.inUse(id)) {
            throw ApiException.conflict("course_in_use",
                    "This course has lecture sessions or quizzes, so its attendance must be kept.");
        }
        courses.delete(id);
        audit.record(caller.actor(), "course.delete", "course:" + id, null,
                Map.of("code", course.code(), "term", course.term(), "registerRows", course.studentCount()));
    }

    static long parseId(String courseId) {
        try {
            long id = Long.parseLong(courseId);
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException e) {
            // fall through
        }
        throw notFound();
    }

    static ApiException notFound() {
        return ApiException.notFound("course_not_found", "No such course.");
    }

    private static long lecturerId(String raw) {
        try {
            long id = Long.parseLong(raw.trim());
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException e) {
            // fall through
        }
        throw lecturerNotFound();
    }

    private static ApiException lecturerNotFound() {
        return ApiException.badRequest("lecturer_not_found", "One of these isn't a lecturer account.");
    }

    private static ApiException venueNotFound() {
        return ApiException.notFound("venue_not_found", "No such venue.");
    }

    private static ApiException exists() {
        return ApiException.conflict("course_exists", "A course with this code and term already exists.");
    }

    private record Clean(String code, String title, String description, String term, Long venueId) {
    }

    /**
     * Lecturer text is cleaned before it is stored (B23): markup removed with the OWASP sanitizer
     * ({@link PlainText}), control characters dropped and spaces collapsed; the description keeps its line breaks.
     */
    private Clean clean(CourseInput in) {
        String description = block(in.description());
        return new Clean(line(in.code(), "code"), line(in.title(), "title"), description, line(in.term(), "term"),
                venue(in.venueId()));
    }

    /** One line of text, at least 2 characters after cleaning, else 400 {@code validation_failed}. */
    private static String line(String value, String field) {
        String clean = PlainText.clean(value).replaceAll("\\p{Cntrl}", " ").strip().replaceAll("\\s{2,}", " ");
        if (clean.length() < 2) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "Some fields are invalid.",
                    Map.of("fields", Map.of(field, "needs at least 2 characters of plain text")));
        }
        return clean;
    }

    /** A block of text with its line breaks and tabs, or null when nothing is left after cleaning. */
    private static String block(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String clean = PlainText.clean(value).replace("\r\n", "\n").replaceAll("[\\p{Cntrl}&&[^\n\t]]", "").strip();
        return clean.isEmpty() ? null : clean;
    }

    /** The default room: null when absent or blank, else an existing venue's id (404 otherwise). */
    private Long venue(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        long id;
        try {
            id = Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw venueNotFound();
        }
        if (id <= 0 || !courses.venueExists(id)) {
            throw venueNotFound();
        }
        return id;
    }
}
