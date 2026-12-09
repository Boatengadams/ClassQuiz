-- Load-test data: course LOAD999 (owned by the first admin), the "Load test hall" venue and 500 linked fake
-- students LOAD-0001 … LOAD-0500 on its register. LOCAL DEV/TEST DATABASES ONLY: never run on production.
-- Remove with cleanup.sql. Pipe cleanup.sql in first to run it again: cat cleanup.sql seed.sql | mariadb …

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

SELECT (SELECT COUNT(*) FROM register_rows WHERE course_id = @course) AS register_rows,
       (SELECT COUNT(*) FROM students WHERE index_number LIKE 'LOAD-%') AS students;
