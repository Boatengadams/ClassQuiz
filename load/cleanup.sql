-- Removes everything seed.sql and load runs created: LOAD999's lectures, check-ins and register, the
-- "Load test hall" venue and the LOAD-#### students with their sessions and devices.
SET @course := (SELECT id FROM courses WHERE code = 'LOAD999' AND term = 'LOAD');
DELETE a FROM attendance a JOIN lecture_sessions s ON s.id = a.lecture_session_id WHERE s.course_id = @course;
DELETE FROM lecture_sessions WHERE course_id = @course;
DELETE FROM register_rows WHERE course_id = @course;
DELETE FROM course_lecturers WHERE course_id = @course;
DELETE FROM courses WHERE id = @course;
DELETE FROM venues WHERE name = 'Load test hall'
  AND NOT EXISTS (SELECT 1 FROM lecture_sessions s WHERE s.venue_id = venues.id);
-- refresh_tokens has no foreign key to students: remove the load students' sign-ins before the students.
DELETE t FROM refresh_tokens t JOIN students st ON t.owner_type = 'STUDENT' AND t.owner_id = st.id
WHERE st.index_number LIKE 'LOAD-%' AND st.google_sub LIKE 'load-test-sub-%';
DELETE FROM students WHERE index_number LIKE 'LOAD-%' AND google_sub LIKE 'load-test-sub-%';
