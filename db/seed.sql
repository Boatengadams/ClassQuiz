-- Dev-only sample data. The app loads it on startup only under the `dev` profile
-- (spring.sql.init in application.properties), after Flyway has migrated the schema.
-- Never load it into production, and never put a real or plaintext password here.
-- Every insert is INSERT IGNORE (the dev lecturer: ON DUPLICATE KEY UPDATE of its hash), so restarting
-- the app does not duplicate rows or fail.

-- Dev lecturer: sign in as lecturer@classquiz.local with the DEV-ONLY password documented under B3 in
-- TASKS.md. Only its BCrypt hash is stored here. This row exists only in dev databases.
-- ON DUPLICATE KEY UPDATE also resets the hash on a dev database migrated from before V2.
INSERT INTO lecturers (email, password_hash, display_name, role)
VALUES ('lecturer@classquiz.local', '{bcrypt}$2a$10$amVNLbmZQXUNrxTdsTTnn.YZF7USopd0igT3PM32D33dMwObVqFaW',
        'Demo Lecturer', 'LECTURER')
ON DUPLICATE KEY UPDATE password_hash = VALUES(password_hash);

-- A dev course for the dev lecturer, with the sample quiz (ready, 2 laps of 3, randomise off). The quiz is found
-- through the course, never by a fixed id. A database seeded before B8 already has it without a course: link it.
INSERT IGNORE INTO courses (code, title, description, term, created_by)
SELECT 'DEV101', 'Introduction to Operating Systems', 'Linux basics, permissions, processes and packages.',
       '2026/27', id
FROM lecturers WHERE email = 'lecturer@classquiz.local';

SET @dev_course = (SELECT id FROM courses WHERE code = 'DEV101' AND term = '2026/27');

-- The dev lecturer teaches it (B14: who teaches a course is in course_lecturers).
INSERT IGNORE INTO course_lecturers (course_id, lecturer_id)
SELECT @dev_course, id FROM lecturers WHERE email = 'lecturer@classquiz.local' AND @dev_course IS NOT NULL;

UPDATE quizzes SET course_id = @dev_course, status = 'ready'
WHERE title = 'Intro to Operating Systems' AND course_id IS NULL AND @dev_course IS NOT NULL;

INSERT INTO quizzes (title, owner, course_id, status)
SELECT 'Intro to Operating Systems', '', @dev_course, 'ready' FROM DUAL
WHERE @dev_course IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM quizzes WHERE course_id = @dev_course AND title = 'Intro to Operating Systems');

SET @dev_quiz = (SELECT MIN(id) FROM quizzes WHERE course_id = @dev_course AND title = 'Intro to Operating Systems');

INSERT IGNORE INTO quiz_laps (quiz_id, lap) VALUES (@dev_quiz, 1), (@dev_quiz, 2);

-- 6 questions, 2 laps of 3
INSERT IGNORE INTO questions (quiz_id, lap, position, topic, text, options, correct_option, seconds) VALUES
(@dev_quiz,1,1,'Linux basics','Which command lists files in a directory?',
 JSON_OBJECT('A','ls','B','cd','C','rm','D','pwd'),'A',15),
(@dev_quiz,1,2,'Linux basics','Which command prints the current working directory?',
 JSON_OBJECT('A','ls','B','pwd','C','mkdir','D','echo'),'B',15),
(@dev_quiz,1,3,'Permissions','What does chmod 755 give the owner?',
 JSON_OBJECT('A','Read only','B','Read and write','C','Read, write, execute','D','Nothing'),'C',20),
(@dev_quiz,2,1,'Processes','Which command shows running processes?',
 JSON_OBJECT('A','ps','B','cat','C','touch','D','mv'),'A',15),
(@dev_quiz,2,2,'Package management','Which command installs a package on Ubuntu?',
 JSON_OBJECT('A','apt install','B','yum install','C','brew install','D','pacman -S'),'A',15),
(@dev_quiz,2,3,'Permissions','Which command changes file ownership?',
 JSON_OBJECT('A','chmod','B','chown','C','chgrp -r','D','umask'),'B',20);
