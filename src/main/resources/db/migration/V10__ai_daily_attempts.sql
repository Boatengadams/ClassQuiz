-- B9 follow-up: every AI generation attempt that passes validation counts against a daily limit per lecturer
-- (UTC day), successful or not. One counter row per lecturer per day.

CREATE TABLE ai_daily_attempts (
  lecturer_id  BIGINT  NOT NULL,
  day          DATE    NOT NULL,
  attempts     INT     NOT NULL DEFAULT 0,
  PRIMARY KEY (lecturer_id, day),
  CONSTRAINT fk_ai_daily_lecturer FOREIGN KEY (lecturer_id) REFERENCES lecturers(id),
  CONSTRAINT chk_ai_daily_attempts CHECK (attempts >= 0)
) ENGINE=InnoDB;
