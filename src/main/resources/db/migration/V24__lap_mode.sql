-- B56: after the lecturer starts the quiz, laps open on their own ('auto', the B21 autopilot) or only when the
-- lecturer opens them ('lecturer'). Existing quizzes keep today's behaviour.
ALTER TABLE quizzes
  ADD COLUMN lap_mode VARCHAR(10) NOT NULL DEFAULT 'auto' AFTER instant_feedback;
