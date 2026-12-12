-- B48: one device (passkey) per student. A student who has more keeps only the oldest (by created_at, then id).
-- Their sessions end, so the removed phone can't keep a passkey-verified sign-in; they sign in again on the
-- device they kept. One audit row per student, actor SYSTEM. Students with one passkey or none are untouched.

INSERT INTO audit_log (actor_type, actor_id, action, target, reason, details)
SELECT 'SYSTEM', NULL, 'student.passkeys_trimmed', CONCAT('student:', student_id),
       'One device per student: kept the oldest passkey.', JSON_OBJECT('removed', COUNT(*) - 1)
FROM passkeys
GROUP BY student_id
HAVING COUNT(*) > 1;

UPDATE refresh_tokens
SET revoked_at = CURRENT_TIMESTAMP(3)
WHERE owner_type = 'STUDENT'
  AND revoked_at IS NULL
  AND owner_id IN (SELECT student_id FROM passkeys GROUP BY student_id HAVING COUNT(*) > 1);

DELETE newer
FROM passkeys newer
JOIN passkeys older
  ON older.student_id = newer.student_id
 AND (older.created_at < newer.created_at OR (older.created_at = newer.created_at AND older.id < newer.id));
