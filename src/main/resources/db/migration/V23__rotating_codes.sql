-- B55: rotating check-in codes. A lecture with code_rotate_seconds set shows a code derived from code_secret and the
-- time (HMAC, see RotatingCodes); its stored `code` is then never accepted. NULL keeps the fixed code.
ALTER TABLE lecture_sessions
  ADD COLUMN code_rotate_seconds INT NULL,
  ADD COLUMN code_secret CHAR(43) NULL;
