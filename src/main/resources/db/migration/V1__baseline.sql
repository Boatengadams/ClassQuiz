-- V1 baseline: the schema that was db/schema.sql before Flyway (section 10 + AI_REPORT from 18.2).
-- Flyway runs this inside the database named in spring.datasource.url, so it does not create or
-- select a database. Create the database once, before the first start:
--   CREATE DATABASE quizdb CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
-- A database that already has these tables is baselined at V1 (spring.flyway.baseline-on-migrate),
-- so this script is not run against it and no data is touched.
-- Never edit this file once it has been applied. Make every change in a new V<n>__<name>.sql.

CREATE TABLE IF NOT EXISTS quizzes (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  title       VARCHAR(200) NOT NULL,
  owner       VARCHAR(100) NOT NULL,
  created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS questions (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  quiz_id         BIGINT NOT NULL,
  lap             INT NOT NULL,
  position        INT NOT NULL,
  topic           VARCHAR(100) NULL,
  text            TEXT NOT NULL,
  options         JSON NOT NULL,               -- {"A":"...","B":"...","C":"...","D":"..."}
  correct_option  CHAR(1) NOT NULL,            -- never sent to phones
  seconds         INT NOT NULL DEFAULT 20,
  explanation     TEXT NULL,                   -- AI-written, lecturer-approved
  status          ENUM('draft','approved') NOT NULL DEFAULT 'approved',
  ai_generated    BOOLEAN NOT NULL DEFAULT FALSE,
  CONSTRAINT fk_q_quiz FOREIGN KEY (quiz_id) REFERENCES quizzes(id) ON DELETE CASCADE,
  CONSTRAINT chk_correct CHECK (correct_option IN ('A','B','C','D')),
  UNIQUE KEY uq_quiz_lap_pos (quiz_id, lap, position)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sessions (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  quiz_id        BIGINT NOT NULL,
  pin            CHAR(6) NOT NULL,
  unlock_code    VARCHAR(12) NOT NULL,
  fallback_code  VARCHAR(32) NULL,             -- longer offline code (section 6)
  laps           INT NOT NULL,
  status         ENUM('created','open','running','ended') NOT NULL DEFAULT 'created',
  grace_seconds  INT NOT NULL DEFAULT 15,
  started_at     TIMESTAMP NULL,
  ended_at       TIMESTAMP NULL,
  created_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_s_quiz FOREIGN KEY (quiz_id) REFERENCES quizzes(id),
  UNIQUE KEY uq_pin (pin)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS participants (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  session_id    BIGINT NOT NULL,
  index_number  VARCHAR(30) NOT NULL,
  name          VARCHAR(120) NOT NULL,
  device_id     VARCHAR(100) NOT NULL,
  token         CHAR(36) NOT NULL,             -- UUID issued on join
  joined_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_p_session FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE,
  UNIQUE KEY uq_session_index (session_id, index_number),   -- one active device per index number
  UNIQUE KEY uq_token (token)
) ENGINE=InnoDB;

-- Source of truth. Primary key makes retries safe (INSERT IGNORE).
CREATE TABLE IF NOT EXISTS answers (
  session_id      BIGINT NOT NULL,
  participant_id  BIGINT NOT NULL,
  question_id     BIGINT NOT NULL,
  chosen          CHAR(1) NULL,                -- NULL = timed out
  time_ms         INT NOT NULL,
  correct         BOOLEAN NOT NULL,
  received_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (session_id, participant_id, question_id),
  CONSTRAINT fk_a_session FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE,
  CONSTRAINT fk_a_part FOREIGN KEY (participant_id) REFERENCES participants(id) ON DELETE CASCADE,
  CONSTRAINT fk_a_question FOREIGN KEY (question_id) REFERENCES questions(id),
  KEY idx_answers_question (session_id, question_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS scores (
  session_id      BIGINT NOT NULL,
  participant_id  BIGINT NOT NULL,
  correct         INT NOT NULL DEFAULT 0,
  total_time_ms   BIGINT NOT NULL DEFAULT 0,
  lap_scores      JSON NULL,                   -- e.g. [4,5,3,5]
  PRIMARY KEY (session_id, participant_id),
  CONSTRAINT fk_sc_session FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE,
  CONSTRAINT fk_sc_part FOREIGN KEY (participant_id) REFERENCES participants(id) ON DELETE CASCADE,
  KEY idx_rank (session_id, correct DESC, total_time_ms ASC)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS question_stats (
  session_id     BIGINT NOT NULL,
  question_id    BIGINT NOT NULL,
  count_a        INT NOT NULL DEFAULT 0,
  count_b        INT NOT NULL DEFAULT 0,
  count_c        INT NOT NULL DEFAULT 0,
  count_d        INT NOT NULL DEFAULT 0,
  total_time_ms  BIGINT NOT NULL DEFAULT 0,
  answered       INT NOT NULL DEFAULT 0,
  timed_out      INT NOT NULL DEFAULT 0,
  PRIMARY KEY (session_id, question_id),
  CONSTRAINT fk_qs_session FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE,
  CONSTRAINT fk_qs_question FOREIGN KEY (question_id) REFERENCES questions(id)
) ENGINE=InnoDB;

-- Added for the AI layer (build later, after the core works)
CREATE TABLE IF NOT EXISTS ai_report (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  session_id   BIGINT NOT NULL,
  summary      TEXT NULL,
  weak_topics  JSON NULL,
  created_at   TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_ai_session FOREIGN KEY (session_id) REFERENCES sessions(id) ON DELETE CASCADE,
  UNIQUE KEY uq_ai_session (session_id)       -- one report per session
) ENGINE=InnoDB;

-- Lecturer accounts (section 12: login for the lecturer)
CREATE TABLE IF NOT EXISTS lecturers (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  username       VARCHAR(60) NOT NULL UNIQUE,
  password_hash  VARCHAR(100) NOT NULL,        -- BCrypt
  display_name   VARCHAR(100) NOT NULL
) ENGINE=InnoDB;
