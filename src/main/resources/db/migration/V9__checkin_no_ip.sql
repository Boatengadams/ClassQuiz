-- Approved 5 Dec 2026: students check in over mobile data, so the client IP says nothing about where they are.
-- It is no longer stored (and existing values are removed with the column). Two new flags (flag only, never a
-- rejection): same_coordinates (raw latitude/longitude identical to another student's in the same session,
-- compared in memory before rounding) and suspicious_accuracy (under 3 m, or a whole number of 5 m or less).

ALTER TABLE attendance
  DROP COLUMN ip,
  MODIFY flags SET('off_campus_ip','low_accuracy','last_minute','same_coordinates','suspicious_accuracy')
    NOT NULL DEFAULT '';
