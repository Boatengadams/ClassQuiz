-- B9: AI question generation. One counter row per lecturer per month (UTC, 'YYYY-MM') for the monthly cap, and
-- a log of each generation with the provider that ran it. No prompt, notes or PDF text is stored.

CREATE TABLE ai_usage (
  lecturer_id  BIGINT   NOT NULL,
  month        CHAR(7)  NOT NULL,
  used         INT      NOT NULL DEFAULT 0,
  PRIMARY KEY (lecturer_id, month),
  CONSTRAINT fk_ai_usage_lecturer FOREIGN KEY (lecturer_id) REFERENCES lecturers(id),
  CONSTRAINT chk_ai_usage_used CHECK (used >= 0)
) ENGINE=InnoDB;

CREATE TABLE ai_generations (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  lecturer_id  BIGINT       NOT NULL,
  quiz_id      BIGINT       NULL,
  provider     VARCHAR(20)  NOT NULL,
  model        VARCHAR(100) NOT NULL,
  source       ENUM('topic','notes','pdf') NOT NULL,
  requested    INT          NOT NULL,
  saved        INT          NOT NULL DEFAULT 0,
  outcome      ENUM('ok','bad_output','unavailable') NOT NULL,
  created_at   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT fk_ai_gen_lecturer FOREIGN KEY (lecturer_id) REFERENCES lecturers(id),
  CONSTRAINT fk_ai_gen_quiz FOREIGN KEY (quiz_id) REFERENCES quizzes(id) ON DELETE SET NULL,
  KEY idx_ai_gen_lecturer (lecturer_id, created_at)
) ENGINE=InnoDB;
