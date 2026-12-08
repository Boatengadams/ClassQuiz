-- B20: a check-in outside the venue's outline but within its margin is accepted and flagged near_edge.
ALTER TABLE attendance
  MODIFY flags SET('off_campus_ip','low_accuracy','last_minute','same_coordinates','suspicious_accuracy','near_edge')
    NOT NULL DEFAULT '';

-- B20: rewriting one draft question is logged like a generation, with its own source.
ALTER TABLE ai_generations
  MODIFY source ENUM('topic','notes','pdf','rewrite') NOT NULL;
