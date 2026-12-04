package com.quiz.course;

/**
 * Whether a course has lecture sessions or quizzes, so it can't be deleted (attendance must be kept).
 * Neither table has a course link yet: lecture sessions arrive with B7 and quizzes get a course with B8, and
 * those tasks provide the real check by declaring their own bean of this type.
 */
public interface CourseUsage {

    boolean inUse(long courseId);
}
