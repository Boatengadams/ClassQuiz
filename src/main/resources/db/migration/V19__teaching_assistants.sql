-- B46: teaching assistants. A TA is a staff account (lecturers table, role TA) that works under one lecturer, on
-- the courses that lecturer ticked. No new data about students.

ALTER TABLE lecturers
  MODIFY COLUMN role ENUM('LECTURER','ADMIN','TA') NOT NULL DEFAULT 'LECTURER',
  ADD COLUMN lecturer_id BIGINT NULL AFTER role,
  ADD COLUMN disabled_at TIMESTAMP(3) NULL AFTER lecturer_id,
  ADD CONSTRAINT fk_lecturer_ta_owner FOREIGN KEY (lecturer_id) REFERENCES lecturers(id),
  ADD KEY idx_lecturer_ta_owner (lecturer_id);

-- An admin's invite makes a lecturer; a lecturer's invite makes a TA (created_by is the inviting lecturer).
ALTER TABLE invites
  ADD COLUMN kind ENUM('LECTURER','TA') NOT NULL DEFAULT 'LECTURER' AFTER email,
  ADD KEY idx_invite_kind_creator (kind, created_by);

-- The courses a TA invite is for.
CREATE TABLE invite_courses (
  invite_id  BIGINT NOT NULL,
  course_id  BIGINT NOT NULL,
  PRIMARY KEY (invite_id, course_id),
  CONSTRAINT fk_ic_invite FOREIGN KEY (invite_id) REFERENCES invites(id) ON DELETE CASCADE,
  CONSTRAINT fk_ic_course FOREIGN KEY (course_id) REFERENCES courses(id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- The courses a TA helps on (ticked by their lecturer).
CREATE TABLE course_assistants (
  course_id  BIGINT       NOT NULL,
  ta_id      BIGINT       NOT NULL,
  added_at   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (course_id, ta_id),
  CONSTRAINT fk_ca_course FOREIGN KEY (course_id) REFERENCES courses(id) ON DELETE CASCADE,
  CONSTRAINT fk_ca_ta     FOREIGN KEY (ta_id)     REFERENCES lecturers(id),
  KEY idx_ca_ta (ta_id)
) ENGINE=InnoDB;

-- Everyone who may work on a course: its lecturers, and the TAs ticked on it whose account is active and whose
-- lecturer still teaches it. Every course access check reads this view (CourseAccess).
CREATE VIEW course_staff AS
  SELECT cl.course_id, cl.lecturer_id AS staff_id
    FROM course_lecturers cl
  UNION ALL
  SELECT ca.course_id, ca.ta_id AS staff_id
    FROM course_assistants ca
    JOIN lecturers t ON t.id = ca.ta_id AND t.role = 'TA' AND t.disabled_at IS NULL
    JOIN course_lecturers owner ON owner.course_id = ca.course_id AND owner.lecturer_id = t.lecturer_id;
