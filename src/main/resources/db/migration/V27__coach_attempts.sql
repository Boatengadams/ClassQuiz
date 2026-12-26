-- B60 security review: every paid call to the AI provider for the coach is counted here before it is made, against
-- the lecturer's monthly allowance (a TA's calls count for their lecturer). At most 3 tries per question, with a
-- growing wait between them; after that the question is skipped.
CREATE TABLE coach_attempts (
  run_id        BIGINT       NOT NULL,
  question_key  BIGINT       NOT NULL,
  payer_id      BIGINT       NOT NULL,
  attempts      INT          NOT NULL DEFAULT 0,
  last_at       TIMESTAMP(3) NOT NULL,
  PRIMARY KEY (run_id, question_key),
  CONSTRAINT fk_coach_attempt_run FOREIGN KEY (run_id) REFERENCES quiz_runs(id),
  KEY idx_coach_attempt_payer (payer_id, last_at)
) ENGINE=InnoDB;
