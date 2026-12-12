-- B47: one-time codes an admin gives a student to link their Google account without the ref number.
-- Only the SHA-256 of the code is stored. Single use, 24 hours; a new code replaces the pending one.
-- Used or expired codes are deleted daily (LinkCodePurge).
CREATE TABLE student_link_codes (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  student_id  BIGINT       NOT NULL,
  code_hash   CHAR(64)     NOT NULL,
  created_by  BIGINT       NULL,
  created_at  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  expires_at  TIMESTAMP(3) NOT NULL,
  used_at     TIMESTAMP(3) NULL,
  CONSTRAINT uq_link_code_hash UNIQUE (code_hash),
  KEY idx_link_code_student (student_id),
  KEY idx_link_code_expires (expires_at),
  CONSTRAINT fk_link_code_student FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE,
  CONSTRAINT fk_link_code_creator FOREIGN KEY (created_by) REFERENCES lecturers(id) ON DELETE SET NULL
) ENGINE=InnoDB;
