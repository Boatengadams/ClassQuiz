-- B40: web push subscriptions (Act 843: only what sending needs). One row per browser push endpoint, owned by a
-- student (students.id) or a lecturer/admin (lecturers.id). Nothing about the device, no IP.
-- Deleted when the user turns notifications off or signs out on that device, when a student is unlinked, when the
-- push service answers 404/410, and by the retention purge once unused for 400 days.
-- The endpoint is ASCII (a URL) so the 2048-character unique key fits InnoDB's 3072-byte limit; binary collation
-- because push services' paths are case-sensitive.
CREATE TABLE push_subscriptions (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  owner_role       ENUM('STUDENT','LECTURER','ADMIN') NOT NULL,
  owner_id         BIGINT        NOT NULL,
  endpoint         VARCHAR(2048) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  p256dh           VARCHAR(200)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  auth             VARCHAR(100)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  created_at       TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  last_success_at  TIMESTAMP(3)  NULL,
  CONSTRAINT uq_push_endpoint UNIQUE (endpoint),
  KEY idx_push_owner (owner_role, owner_id)
) ENGINE=InnoDB;
