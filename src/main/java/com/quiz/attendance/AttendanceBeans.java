package com.quiz.attendance;

import com.quiz.course.CourseUsage;
import com.quiz.venue.VenueUsage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The real usage checks (they replace the B4 and B6 stand-ins: a course or venue with lecture sessions can't be
 * deleted, so attendance is kept) and the quiz stand-in until B8.
 */
@Configuration
public class AttendanceBeans {

    @Bean
    @Primary
    CourseUsage lectureSessionCourseUsage(JdbcTemplate jdbc) {
        return courseId -> Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM lecture_sessions WHERE course_id = ?)", Boolean.class, courseId));
    }

    @Bean
    @Primary
    VenueUsage lectureSessionVenueUsage(JdbcTemplate jdbc) {
        return venueId -> Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM lecture_sessions WHERE venue_id = ?)", Boolean.class, venueId));
    }

    @Bean
    @ConditionalOnMissingBean(LectureQuizzes.class)
    LectureQuizzes noQuizzesYet() {
        return LectureQuizzes.NONE;
    }
}
