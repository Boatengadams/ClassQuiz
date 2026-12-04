package com.quiz.course;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Collection;
import java.util.Set;

/** Stand-ins until the tasks that own the data provide real beans (B5 links, B7/B8 sessions and quizzes). */
@Configuration
public class CourseDefaults {

    @Bean
    @ConditionalOnMissingBean(StudentLinks.class)
    StudentLinks noStudentLinksYet() {
        return new StudentLinks() {
            @Override
            public Set<String> linked(Collection<String> indexNumbers) {
                return Set.of();
            }

            @Override
            public boolean refMatches(String indexNumber, String refId) {
                return true;
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean(CourseUsage.class)
    CourseUsage noCourseUsageYet() {
        return courseId -> false;
    }
}
