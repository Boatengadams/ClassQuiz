-- Sample data for the prototype. Run after schema.sql
USE quizdb;

-- Lecturer: username "lecturer", password "changeme"
-- (BCrypt hash is a placeholder: replace it with one the backend generates)
INSERT INTO lecturers (username, password_hash, display_name)
VALUES ('lecturer', '{noop}changeme', 'Demo Lecturer');

INSERT INTO quizzes (id, title, owner) VALUES (1, 'Intro to Operating Systems', 'lecturer');

-- 6 questions, 2 laps of 3
INSERT INTO questions (quiz_id, lap, position, topic, text, options, correct_option, seconds) VALUES
(1,1,1,'Linux basics','Which command lists files in a directory?',
 JSON_OBJECT('A','ls','B','cd','C','rm','D','pwd'),'A',15),
(1,1,2,'Linux basics','Which command prints the current working directory?',
 JSON_OBJECT('A','ls','B','pwd','C','mkdir','D','echo'),'B',15),
(1,1,3,'Permissions','What does chmod 755 give the owner?',
 JSON_OBJECT('A','Read only','B','Read and write','C','Read, write, execute','D','Nothing'),'C',20),
(1,2,1,'Processes','Which command shows running processes?',
 JSON_OBJECT('A','ps','B','cat','C','touch','D','mv'),'A',15),
(1,2,2,'Package management','Which command installs a package on Ubuntu?',
 JSON_OBJECT('A','apt install','B','yum install','C','brew install','D','pacman -S'),'A',15),
(1,2,3,'Permissions','Which command changes file ownership?',
 JSON_OBJECT('A','chmod','B','chown','C','chgrp -r','D','umask'),'B',20);

-- A ready session: PIN 123456, unlock code OPEN42
INSERT INTO sessions (id, quiz_id, pin, unlock_code, fallback_code, laps, status)
VALUES (1, 1, '123456', 'OPEN42', 'FALLBACK-7XQ2-M9KD', 2, 'created');
