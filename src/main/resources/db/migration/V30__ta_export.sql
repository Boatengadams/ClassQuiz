-- B65: whether a teaching assistant may download attendance exports. Off for every TA until their lecturer turns
-- it on. Only meaningful for role 'TA'.
ALTER TABLE lecturers
  ADD COLUMN may_export BOOLEAN NOT NULL DEFAULT FALSE;
