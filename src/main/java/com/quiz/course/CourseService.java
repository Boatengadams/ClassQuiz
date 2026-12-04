package com.quiz.course;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.course.CourseDtos.Course;
import com.quiz.course.CourseDtos.CourseInput;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Courses: a lecturer manages their own, an admin manages all. Another lecturer's course is "not found". */
@Service
public class CourseService {

    private final CourseRepository courses;
    private final CourseUsage usage;
    private final AuditService audit;

    public CourseService(CourseRepository courses, CourseUsage usage, AuditService audit) {
        this.courses = courses;
        this.usage = usage;
        this.audit = audit;
    }

    public List<Course> list(Caller caller) {
        return courses.list(caller.admin() ? null : caller.id());
    }

    /** The course if the caller manages it, else 404 {@code course_not_found} (no hint that it exists). */
    public Course get(Caller caller, String courseId) {
        long id = parseId(courseId);
        Course course = courses.find(id).orElseThrow(CourseService::notFound);
        if (!caller.manages(Long.parseLong(course.lecturerId()))) {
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
            id = courses.insert(c.code, c.title, c.description, c.term, caller.id());
        } catch (DuplicateKeyException race) {
            throw exists();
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
            courses.update(id, c.code, c.title, c.description, c.term);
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

    private static ApiException exists() {
        return ApiException.conflict("course_exists", "A course with this code and term already exists.");
    }

    private record Clean(String code, String title, String description, String term) {
    }

    private static Clean clean(CourseInput in) {
        String description = in.description() == null || in.description().isBlank() ? null : in.description().trim();
        return new Clean(in.code().trim(), in.title().trim(), description, in.term().trim());
    }
}
