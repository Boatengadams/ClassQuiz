package com.quiz.course;

import com.quiz.course.CourseDtos.Course;
import com.quiz.course.CourseDtos.CourseInput;
import com.quiz.course.CourseDtos.CourseLecturers;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/courses")
@PreAuthorize("hasAnyRole('LECTURER', 'ADMIN')")
public class CourseController {

    private final CourseService courses;

    public CourseController(CourseService courses) {
        this.courses = courses;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public List<Course> list(@AuthenticationPrincipal Jwt jwt) {
        return courses.list(Caller.of(jwt));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Course create(@Valid @RequestBody CourseInput body, @AuthenticationPrincipal Jwt jwt) {
        return courses.create(Caller.of(jwt), body);
    }

    @GetMapping("/{courseId}")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public Course get(@PathVariable String courseId, @AuthenticationPrincipal Jwt jwt) {
        return courses.get(Caller.of(jwt), courseId);
    }

    @PutMapping("/{courseId}")
    public Course update(@PathVariable String courseId, @Valid @RequestBody CourseInput body,
                         @AuthenticationPrincipal Jwt jwt) {
        return courses.update(Caller.of(jwt), courseId, body);
    }

    @PutMapping("/{courseId}/lecturers")
    @PreAuthorize("hasRole('ADMIN')")
    public Course setLecturers(@PathVariable String courseId, @Valid @RequestBody CourseLecturers body,
                               @AuthenticationPrincipal Jwt jwt) {
        return courses.setLecturers(Caller.of(jwt), courseId, body);
    }

    @DeleteMapping("/{courseId}")
    public ResponseEntity<Void> delete(@PathVariable String courseId, @AuthenticationPrincipal Jwt jwt) {
        courses.delete(Caller.of(jwt), courseId);
        return ResponseEntity.noContent().build();
    }
}
