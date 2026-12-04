-- V2 (B3): lecturer sign-in by email with roles, lecturer invites, rotating refresh tokens and an
-- insert-only audit log. Never edit this file once it has been applied; make changes in a new V<n>.

-- Lecturers move from username to email. Existing rows (from the old schema or the dev seed) get the
-- placeholder address <username>@classquiz.local so they keep working; the dev seed sets its own row.
ALTER TABLE lecturers
  ADD COLUMN email      VARCHAR(254) NULL AFTER id,
  ADD COLUMN role       ENUM('LECTURER','ADMIN') NOT NULL DEFAULT 'LECTURER' AFTER display_name,
  ADD COLUMN created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP;

UPDATE lecturers SET email = LOWER(CONCAT(username, '@classquiz.local')) WHERE email IS NULL;

ALTER TABLE lecturers
  MODIFY COLUMN email VARCHAR(254) NOT NULL,
  ADD CONSTRAINT uq_lecturer_email UNIQUE (email),
  DROP COLUMN username;

-- Single-use lecturer invites. Only the SHA-256 of the token is stored.
CREATE TABLE invites (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  email       VARCHAR(254) NOT NULL,
  token_hash  CHAR(64) NOT NULL,
  created_by  BIGINT NOT NULL,
  created_at  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  expires_at  TIMESTAMP(3) NOT NULL,
  used_at     TIMESTAMP(3) NULL,
  revoked_at  TIMESTAMP(3) NULL,
  CONSTRAINT uq_invite_token UNIQUE (token_hash),
  CONSTRAINT fk_invite_admin FOREIGN KEY (created_by) REFERENCES lecturers(id),
  KEY idx_invite_email (email)
) ENGINE=InnoDB;

-- Rotating refresh tokens. Only the SHA-256 of the token is stored. A token is used once: refreshing
-- marks it used and inserts its replacement in the same family. Reusing a used token revokes the family.
-- owner_type LECTURER covers lecturers and admins (lecturers table); STUDENT comes with B5.
CREATE TABLE refresh_tokens (
  id                BIGINT AUTO_INCREMENT PRIMARY KEY,
  owner_type        ENUM('LECTURER','STUDENT') NOT NULL,
  owner_id          BIGINT NOT NULL,
  family_id         CHAR(36) NOT NULL,
  token_hash        CHAR(64) NOT NULL,
  passkey_verified  BOOLEAN NOT NULL DEFAULT FALSE,
  created_at        TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  expires_at        TIMESTAMP(3) NOT NULL,
  used_at           TIMESTAMP(3) NULL,
  revoked_at        TIMESTAMP(3) NULL,
  replaced_by       BIGINT NULL,
  CONSTRAINT uq_refresh_hash UNIQUE (token_hash),
  KEY idx_refresh_family (family_id),
  KEY idx_refresh_owner (owner_type, owner_id)
) ENGINE=InnoDB;

-- Who did what, when and why. Insert-only: the triggers below reject every UPDATE and DELETE.
CREATE TABLE audit_log (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  actor_type  VARCHAR(20) NOT NULL,
  actor_id    VARCHAR(64) NULL,
  action      VARCHAR(60) NOT NULL,
  target      VARCHAR(255) NULL,
  reason      VARCHAR(500) NULL,
  details     JSON NULL,
  created_at  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY idx_audit_action (action, created_at),
  KEY idx_audit_target (target)
) ENGINE=InnoDB;

CREATE TRIGGER audit_log_no_update BEFORE UPDATE ON audit_log FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is insert-only';

CREATE TRIGGER audit_log_no_delete BEFORE DELETE ON audit_log FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is insert-only';
