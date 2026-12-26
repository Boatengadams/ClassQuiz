-- B52: one signed-in phone per student. Each passkey-verified session remembers the browser it was started in,
-- as the SHA-256 of that browser's random cq_device cookie (never the cookie itself). Sessions from before this
-- migration have none and are treated as the student's current browser the next time they sign in.
ALTER TABLE refresh_tokens ADD COLUMN device_hash CHAR(64) NULL;
