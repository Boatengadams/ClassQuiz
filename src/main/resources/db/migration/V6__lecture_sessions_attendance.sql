-- B7: lecture sessions (one code per lecture), attendance records (check-ins and manual marks) and the
-- per-session attempt counter. Only the inside/outside result, the accuracy, a location rounded to 3 decimals
-- (about 100 m) and the IP are stored for a check-in; never a track.

CREATE TABLE lecture_sessions (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  course_id   BIGINT       NOT NULL,
  venue_id    BIGINT       NOT NULL,
  quiz_id     BIGINT       NULL,
  run_id      BIGINT       NULL,
  code        CHAR(6)      NOT NULL,
  opened_by   BIGINT       NOT NULL,
  opens_at    TIMESTAMP(3) NOT NULL,
  closes_at   TIMESTAMP(3) NOT NULL,
  closed_at   TIMESTAMP(3) NULL,
  created_at  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT fk_ls_course FOREIGN KEY (course_id) REFERENCES courses(id),
  CONSTRAINT fk_ls_venue FOREIGN KEY (venue_id) REFERENCES venues(id),
  CONSTRAINT fk_ls_opened_by FOREIGN KEY (opened_by) REFERENCES lecturers(id),
  KEY idx_ls_code (code, closes_at),
  KEY idx_ls_course (course_id, id)
) ENGINE=InnoDB;

CREATE TABLE attendance (
  id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
  lecture_session_id  BIGINT        NOT NULL,
  student_id          BIGINT        NOT NULL,
  status              ENUM('present','absent','excused') NOT NULL,
  source              ENUM('checkin','manual') NOT NULL,
  inside_venue        BOOLEAN       NULL,
  accuracy_m          DECIMAL(8,1)  NULL,
  lat                 DECIMAL(6,3)  NULL,
  lng                 DECIMAL(7,3)  NULL,
  ip                  VARCHAR(45)   NULL,
  flags               SET('off_campus_ip','low_accuracy','last_minute') NOT NULL DEFAULT '',
  created_at          TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  reason              VARCHAR(500)  NULL,
  marked_by           BIGINT        NULL,
  marked_at           TIMESTAMP(3)  NULL,
  CONSTRAINT uq_attendance_session_student UNIQUE (lecture_session_id, student_id),
  CONSTRAINT fk_att_session FOREIGN KEY (lecture_session_id) REFERENCES lecture_sessions(id),
  CONSTRAINT fk_att_student FOREIGN KEY (student_id) REFERENCES students(id),
  CONSTRAINT fk_att_marked_by FOREIGN KEY (marked_by) REFERENCES lecturers(id),
  KEY idx_att_session (lecture_session_id, id)
) ENGINE=InnoDB;

-- Failed check-in attempts (wrong index, not enrolled, GPS too coarse, outside the venue) per student per session.
CREATE TABLE check_in_attempts (
  lecture_session_id  BIGINT NOT NULL,
  student_id          BIGINT NOT NULL,
  failures            INT    NOT NULL DEFAULT 0,
  PRIMARY KEY (lecture_session_id, student_id)
) ENGINE=InnoDB;
