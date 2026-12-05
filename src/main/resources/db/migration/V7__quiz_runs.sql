-- B8: quizzes belong to a course and have settings; one quiz run per lecture session; the questions each student
-- is served (seeded order, x of n) and their answers. Offline mode is gone: the unlock and fallback codes and the
-- unused question_stats table are dropped. The B1 tables (sessions, participants, answers, scores) are no longer
-- used by the API and are kept only for their old data.

DROP TABLE IF EXISTS question_stats;

ALTER TABLE sessions
  DROP COLUMN unlock_code,
  DROP COLUMN fallback_code;

ALTER TABLE quizzes
  MODIFY owner VARCHAR(100) NOT NULL DEFAULT '',
  ADD COLUMN course_id       BIGINT       NULL,
  ADD COLUMN status          ENUM('draft','ready') NOT NULL DEFAULT 'draft',
  ADD COLUMN randomise       BOOLEAN      NOT NULL DEFAULT FALSE,
  ADD COLUMN default_seconds INT          NOT NULL DEFAULT 20,
  ADD COLUMN version         INT          NOT NULL DEFAULT 0,
  ADD COLUMN updated_at      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  ADD CONSTRAINT fk_quiz_course FOREIGN KEY (course_id) REFERENCES courses(id),
  ADD KEY idx_quiz_course (course_id, updated_at);

-- A question removed from a quiz that has runs must stay for their reports: it is hidden, not deleted.
ALTER TABLE questions
  ADD COLUMN deleted_at TIMESTAMP(3) NULL;

-- Per-lap settings: x of n (questions_per_student NULL = all).
CREATE TABLE quiz_laps (
  quiz_id                BIGINT NOT NULL,
  lap                    INT    NOT NULL,
  questions_per_student  INT    NULL,
  PRIMARY KEY (quiz_id, lap),
  CONSTRAINT fk_ql_quiz FOREIGN KEY (quiz_id) REFERENCES quizzes(id) ON DELETE CASCADE
) ENGINE=InnoDB;

INSERT INTO quiz_laps (quiz_id, lap)
SELECT DISTINCT quiz_id, lap FROM questions;

CREATE TABLE quiz_runs (
  id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
  quiz_id             BIGINT       NOT NULL,
  lecture_session_id  BIGINT       NOT NULL,
  laps                INT          NOT NULL,
  unlocked_lap        INT          NOT NULL DEFAULT 1,
  lap_released_at     TIMESTAMP(3) NOT NULL,
  ended_at            TIMESTAMP(3) NULL,
  answers_released    BOOLEAN      NOT NULL DEFAULT FALSE,
  created_at          TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT uq_run_lecture_session UNIQUE (lecture_session_id),
  CONSTRAINT fk_run_quiz FOREIGN KEY (quiz_id) REFERENCES quizzes(id),
  CONSTRAINT fk_run_lecture_session FOREIGN KEY (lecture_session_id) REFERENCES lecture_sessions(id)
) ENGINE=InnoDB;

-- When a student was first served a lap (the start of their answer times).
CREATE TABLE served_laps (
  run_id      BIGINT       NOT NULL,
  student_id  BIGINT       NOT NULL,
  lap         INT          NOT NULL,
  served_at   TIMESTAMP(3) NOT NULL,
  PRIMARY KEY (run_id, student_id, lap),
  CONSTRAINT fk_sl_run FOREIGN KEY (run_id) REFERENCES quiz_runs(id),
  CONSTRAINT fk_sl_student FOREIGN KEY (student_id) REFERENCES students(id)
) ENGINE=InnoDB;

-- The questions each student got, in their order. Fixed at the first fetch.
CREATE TABLE served_questions (
  run_id       BIGINT NOT NULL,
  student_id   BIGINT NOT NULL,
  lap          INT    NOT NULL,
  number       INT    NOT NULL,
  question_id  BIGINT NOT NULL,
  PRIMARY KEY (run_id, student_id, question_id),
  CONSTRAINT uq_served_number UNIQUE (run_id, student_id, lap, number),
  CONSTRAINT fk_sq_lap FOREIGN KEY (run_id, student_id, lap) REFERENCES served_laps(run_id, student_id, lap),
  CONSTRAINT fk_sq_question FOREIGN KEY (question_id) REFERENCES questions(id)
) ENGINE=InnoDB;

-- One answer per (run, student, question): INSERT IGNORE makes retries safe. time_ms is measured on the server.
CREATE TABLE run_answers (
  run_id       BIGINT       NOT NULL,
  student_id   BIGINT       NOT NULL,
  question_id  BIGINT       NOT NULL,
  lap          INT          NOT NULL,
  chosen       CHAR(1)      NULL,
  time_ms      INT          NOT NULL,
  correct      BOOLEAN      NOT NULL,
  received_at  TIMESTAMP(3) NOT NULL,
  PRIMARY KEY (run_id, student_id, question_id),
  CONSTRAINT fk_ra_served FOREIGN KEY (run_id, student_id, question_id)
    REFERENCES served_questions(run_id, student_id, question_id),
  CONSTRAINT chk_ra_chosen CHECK (chosen IS NULL OR chosen IN ('A','B','C','D'))
) ENGINE=InnoDB;

ALTER TABLE lecture_sessions
  ADD CONSTRAINT fk_ls_quiz FOREIGN KEY (quiz_id) REFERENCES quizzes(id),
  ADD CONSTRAINT fk_ls_run FOREIGN KEY (run_id) REFERENCES quiz_runs(id);
