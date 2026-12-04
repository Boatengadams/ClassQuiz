-- B5: student accounts (Google link by sub, linked ref hash, consent), link lockout and alerts, passkeys.

-- The link lives on the student, never on register rows: deleting or editing a row can't move it.
-- ref_hash is SHA-256 of "<index lower-case>:<ref lower-case>" (the ref the student linked with).
ALTER TABLE students
  ADD COLUMN google_sub       VARCHAR(255) NULL,
  ADD COLUMN display_name     VARCHAR(120) NULL,
  ADD COLUMN ref_hash         CHAR(64)     NULL,
  ADD COLUMN linked_at        TIMESTAMP(3) NULL,
  ADD COLUMN consent_at       TIMESTAMP(3) NULL,
  ADD COLUMN consent_version  VARCHAR(20)  NULL,
  ADD COLUMN webauthn_handle  VARCHAR(64)  NULL,
  ADD CONSTRAINT uq_student_google UNIQUE (google_sub),
  ADD CONSTRAINT uq_student_webauthn UNIQUE (webauthn_handle);

-- A Google sign-in waiting for the student to link (the cq_link cookie). Only the token's SHA-256 is stored.
CREATE TABLE pending_links (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  token_hash  CHAR(64)     NOT NULL,
  google_sub  VARCHAR(255) NOT NULL,
  created_at  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  expires_at  TIMESTAMP(3) NOT NULL,
  CONSTRAINT uq_pending_token UNIQUE (token_hash)
) ENGINE=InnoDB;

-- Failed link attempts per (index + Google account). The 3rd locks that account out of that index until an
-- admin unlinks (which deletes the index's rows here).
CREATE TABLE link_failures (
  index_number  VARCHAR(30)  NOT NULL,
  google_sub    VARCHAR(255) NOT NULL,
  failures      INT          NOT NULL DEFAULT 0,
  locked_at     TIMESTAMP(3) NULL,
  updated_at    TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (index_number, google_sub)
) ENGINE=InnoDB;

-- Every failed link attempt, for the 24-hour alert (10 on one index from any accounts). Never locks anything.
CREATE TABLE link_attempts (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  index_number  VARCHAR(30)  NOT NULL,
  google_sub    VARCHAR(255) NOT NULL,
  created_at    TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY idx_link_attempt_index (index_number, created_at)
) ENGINE=InnoDB;

-- A student's passkeys (at most 2, enforced by the service). credential_id is base64url. attested_credential
-- holds the authenticator's AAGUID, credential ID and public key (WebAuthn attested credential data); no
-- attestation certificates are kept (attestation "none").
CREATE TABLE passkeys (
  id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
  student_id          BIGINT        NOT NULL,
  credential_id       VARCHAR(512)  NOT NULL,
  attested_credential BLOB          NOT NULL,
  sign_count          BIGINT        NOT NULL DEFAULT 0,
  uv_initialized      BOOLEAN       NOT NULL DEFAULT FALSE,
  backup_eligible     BOOLEAN       NOT NULL DEFAULT FALSE,
  backup_state        BOOLEAN       NOT NULL DEFAULT FALSE,
  transports          VARCHAR(200)  NULL,
  label               VARCHAR(60)   NOT NULL,
  created_at          TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  last_used_at        TIMESTAMP(3)  NULL,
  CONSTRAINT uq_passkey_credential UNIQUE (credential_id),
  CONSTRAINT fk_passkey_student FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE,
  KEY idx_passkey_student (student_id)
) ENGINE=InnoDB;
