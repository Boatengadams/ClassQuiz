-- B58: a student's own setting: whether the quiz plays short sounds. On unless they switch it off.
ALTER TABLE students
  ADD COLUMN sound BOOLEAN NOT NULL DEFAULT TRUE;
