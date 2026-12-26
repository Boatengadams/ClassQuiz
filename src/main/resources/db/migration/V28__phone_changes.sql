-- B61: a student asks, from a new phone, to move their account to it; an admin, or a lecturer or TA of one of their
-- courses, decides. One open request per student (pending_student is only set while pending). device_hash is the
-- asking browser's cq_device hash (B52): after approval only that browser may add the new passkey, once, within
-- approved_until; consumed_at marks the passkey added (or the binding cleared by an admin reset).
CREATE TABLE phone_change_requests (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  student_id       BIGINT        NOT NULL,
  reason           VARCHAR(12)   NOT NULL,
  note             VARCHAR(300)  NULL,
  device_hash      CHAR(64)      NOT NULL,
  status           VARCHAR(10)   NOT NULL DEFAULT 'pending',
  created_at       TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  decided_by       BIGINT        NULL,
  decided_at       TIMESTAMP(3)  NULL,
  decision_reason  VARCHAR(300)  NULL,
  approved_until   TIMESTAMP(3)  NULL,
  consumed_at      TIMESTAMP(3)  NULL,
  pending_student  BIGINT AS (IF(status = 'pending', student_id, NULL)) PERSISTENT,
  CONSTRAINT uq_phone_change_pending UNIQUE (pending_student),
  CONSTRAINT fk_phone_change_student FOREIGN KEY (student_id) REFERENCES students(id),
  CONSTRAINT fk_phone_change_decider FOREIGN KEY (decided_by) REFERENCES lecturers(id),
  CONSTRAINT chk_phone_change_reason CHECK (reason IN ('lost', 'broken', 'new_phone', 'other')),
  CONSTRAINT chk_phone_change_status CHECK (status IN ('pending', 'approved', 'refused', 'cancelled')),
  KEY idx_phone_change_student (student_id, id)
) ENGINE=InnoDB;
