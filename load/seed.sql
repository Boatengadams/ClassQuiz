-- Load-test data: course LOAD999 (owned by the first admin), the "Load test hall" venue, 500 linked fake
-- students LOAD-0001 … LOAD-0500 on its register and the "Load test quiz" (2 laps × 10 questions, 20 s each).
-- LOCAL DEV/TEST DATABASES ONLY (or the Railway staging environment): never run on production.
-- Re-running this file is safe: first clear only the synthetic LOAD999/LOAD-% fixture and its dependent rows.

SET @course := (SELECT id FROM courses WHERE code = 'LOAD999' AND term = 'LOAD');
DELETE a FROM attendance a JOIN lecture_sessions s ON s.id = a.lecture_session_id WHERE s.course_id = @course;
DELETE c FROM check_in_attempts c JOIN lecture_sessions s ON s.id = c.lecture_session_id WHERE s.course_id = @course;
DELETE ra FROM run_answers ra JOIN quiz_runs r ON r.id = ra.run_id
  JOIN lecture_sessions s ON s.id = r.lecture_session_id WHERE s.course_id = @course;
DELETE sq FROM served_questions sq JOIN quiz_runs r ON r.id = sq.run_id
  JOIN lecture_sessions s ON s.id = r.lecture_session_id WHERE s.course_id = @course;
DELETE sl FROM served_laps sl JOIN quiz_runs r ON r.id = sl.run_id
  JOIN lecture_sessions s ON s.id = r.lecture_session_id WHERE s.course_id = @course;
UPDATE lecture_sessions SET run_id = NULL WHERE course_id = @course;
DELETE r FROM quiz_runs r JOIN lecture_sessions s ON s.id = r.lecture_session_id WHERE s.course_id = @course;
DELETE FROM lecture_sessions WHERE course_id = @course;
DELETE FROM quizzes WHERE course_id = @course;
DELETE FROM register_rows WHERE course_id = @course;
DELETE FROM course_lecturers WHERE course_id = @course;
DELETE FROM courses WHERE id = @course;
DELETE FROM venues WHERE name = 'Load test hall'
  AND NOT EXISTS (SELECT 1 FROM lecture_sessions s WHERE s.venue_id = venues.id);
DELETE t FROM refresh_tokens t JOIN students st ON t.owner_type = 'STUDENT' AND t.owner_id = st.id
WHERE st.index_number LIKE 'LOAD-%' AND st.google_sub LIKE 'load-test-sub-%';
DELETE FROM students WHERE index_number LIKE 'LOAD-%' AND google_sub LIKE 'load-test-sub-%';

SET @admin := (SELECT id FROM lecturers WHERE role = 'ADMIN' ORDER BY id LIMIT 1);
-- Since V11 a course has no lecturer_id: created_by records who made it and course_lecturers who teaches it.
INSERT INTO courses (code, title, term, created_by) VALUES ('LOAD999', 'Load test course', 'LOAD', @admin);
SET @course := LAST_INSERT_ID();
INSERT INTO course_lecturers (course_id, lecturer_id) VALUES (@course, @admin);

-- about 220 m × 220 m around (6.6745, -1.5725); x = longitude, y = latitude
INSERT INTO venues (name, area) VALUES ('Load test hall', ST_GeomFromText(
  'POLYGON((-1.5735 6.6735, -1.5715 6.6735, -1.5715 6.6755, -1.5735 6.6755, -1.5735 6.6735))', 4326));

INSERT INTO students (index_number, google_sub, display_name, linked_at)
WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 500)
SELECT CONCAT('LOAD-', LPAD(i, 4, '0')), CONCAT('load-test-sub-', i), CONCAT('Load Student ', i), NOW(3) FROM n;

INSERT INTO register_rows (course_id, name, ref_id, index_number)
WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 500)
SELECT @course, CONCAT('Load Student ', i), CONCAT('LOADREF', LPAD(i, 4, '0')), CONCAT('LOAD-', LPAD(i, 4, '0'))
FROM n;

-- B31: the quiz load/hall.js runs on this course. Ready, randomised order and instant feedback on (the heavier
-- paths), every student gets all 10 questions of each lap.
INSERT INTO quizzes (title, owner, course_id, status, randomise, instant_feedback, default_seconds, updated_at)
VALUES ('Load test quiz', '', @course, 'ready', TRUE, TRUE, 20, CURRENT_TIMESTAMP(3));
SET @quiz := LAST_INSERT_ID();
INSERT INTO quiz_laps (quiz_id, lap, questions_per_student) VALUES (@quiz, 1, NULL), (@quiz, 2, NULL);

INSERT INTO questions (quiz_id, lap, position, topic, text, options, correct_option, seconds, explanation, status,
                       ai_generated)
WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 20)
SELECT @quiz, 1 + (i - 1) DIV 10, 1 + (i - 1) MOD 10, 'Load',
       CONCAT('Load test question ', i, ': which option is right?'),
       JSON_OBJECT('A', CONCAT('Option A of ', i), 'B', CONCAT('Option B of ', i),
                   'C', CONCAT('Option C of ', i), 'D', CONCAT('Option D of ', i)),
       ELT(1 + (i - 1) MOD 4, 'A', 'B', 'C', 'D'), 20, CONCAT('Explanation of question ', i), 'approved', FALSE
FROM n;

SELECT (SELECT COUNT(*) FROM register_rows WHERE course_id = @course) AS register_rows,
       (SELECT COUNT(*) FROM students WHERE index_number LIKE 'LOAD-%') AS students,
       (SELECT COUNT(*) FROM questions WHERE quiz_id = @quiz) AS quiz_questions;
