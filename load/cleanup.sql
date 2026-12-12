-- Removes everything seed.sql and load runs created: LOAD999's lectures, check-ins, failed-attempt counts, quiz
-- runs (served laps and questions, answers), the "Load test quiz", the register, the "Load test hall" venue and
-- the LOAD-#### students with their sessions and devices. audit_log rows stay: that table is insert-only.
SET @course := (SELECT id FROM courses WHERE code = 'LOAD999' AND term = 'LOAD');
DELETE a FROM attendance a JOIN lecture_sessions s ON s.id = a.lecture_session_id WHERE s.course_id = @course;
DELETE c FROM check_in_attempts c JOIN lecture_sessions s ON s.id = c.lecture_session_id WHERE s.course_id = @course;
-- quiz runs: answers → served questions → served laps, then break the session ↔ run cycle and drop the runs
DELETE ra FROM run_answers ra JOIN quiz_runs r ON r.id = ra.run_id
  JOIN lecture_sessions s ON s.id = r.lecture_session_id WHERE s.course_id = @course;
DELETE sq FROM served_questions sq JOIN quiz_runs r ON r.id = sq.run_id
  JOIN lecture_sessions s ON s.id = r.lecture_session_id WHERE s.course_id = @course;
DELETE sl FROM served_laps sl JOIN quiz_runs r ON r.id = sl.run_id
  JOIN lecture_sessions s ON s.id = r.lecture_session_id WHERE s.course_id = @course;
UPDATE lecture_sessions SET run_id = NULL WHERE course_id = @course;
DELETE r FROM quiz_runs r JOIN lecture_sessions s ON s.id = r.lecture_session_id WHERE s.course_id = @course;
DELETE FROM lecture_sessions WHERE course_id = @course;
-- questions and quiz_laps go with the quiz (ON DELETE CASCADE)
DELETE FROM quizzes WHERE course_id = @course;
DELETE FROM register_rows WHERE course_id = @course;
DELETE FROM course_lecturers WHERE course_id = @course;
DELETE FROM courses WHERE id = @course;
DELETE FROM venues WHERE name = 'Load test hall'
  AND NOT EXISTS (SELECT 1 FROM lecture_sessions s WHERE s.venue_id = venues.id);
-- refresh_tokens has no foreign key to students: remove the load students' sign-ins before the students.
DELETE t FROM refresh_tokens t JOIN students st ON t.owner_type = 'STUDENT' AND t.owner_id = st.id
WHERE st.index_number LIKE 'LOAD-%' AND st.google_sub LIKE 'load-test-sub-%';
DELETE FROM students WHERE index_number LIKE 'LOAD-%' AND google_sub LIKE 'load-test-sub-%';

SELECT (SELECT COUNT(*) FROM courses WHERE code LIKE 'LOAD%') AS courses,
       (SELECT COUNT(*) FROM quizzes WHERE title LIKE 'Load test%') AS quizzes,
       (SELECT COUNT(*) FROM venues WHERE name LIKE 'Load test%') AS venues,
       (SELECT COUNT(*) FROM students WHERE index_number LIKE 'LOAD-%') AS students,
       (SELECT COUNT(*) FROM register_rows WHERE index_number LIKE 'LOAD-%') AS register_rows;
