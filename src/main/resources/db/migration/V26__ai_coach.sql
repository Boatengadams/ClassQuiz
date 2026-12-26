-- B60: the AI coach. Per quiz: off, a note after each question closes, a summary at the end, or both.
ALTER TABLE quizzes
  ADD COLUMN ai_coach VARCHAR(10) NOT NULL DEFAULT 'off' AFTER lap_mode;

-- One note per question of a run (question_key = the question id), and one summary (question_key = 0). The text
-- is the model's plain reply about counts and times; no student data is ever sent or stored here.
CREATE TABLE run_coach_notes (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  run_id        BIGINT        NOT NULL,
  question_key  BIGINT        NOT NULL,
  lecturer_id   BIGINT        NOT NULL,
  text          VARCHAR(1200) NOT NULL,
  created_at    TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT uq_coach_note UNIQUE (run_id, question_key),
  CONSTRAINT fk_coach_run FOREIGN KEY (run_id) REFERENCES quiz_runs(id),
  KEY idx_coach_lecturer (lecturer_id, created_at)
) ENGINE=InnoDB;
