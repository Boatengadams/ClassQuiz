-- B22: the lecturer chooses per quiz whether students see right/wrong after each answer. Existing quizzes: off.
ALTER TABLE quizzes
  ADD COLUMN instant_feedback BOOLEAN NOT NULL DEFAULT FALSE AFTER randomise;

-- B22: a student's own setting: whether the app may vibrate their phone. On unless they switch it off.
ALTER TABLE students
  ADD COLUMN haptics BOOLEAN NOT NULL DEFAULT TRUE;
