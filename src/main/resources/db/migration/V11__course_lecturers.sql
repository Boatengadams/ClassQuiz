-- B14: a course can have several lecturers, set by the admin, and a default room.

-- Who teaches the course. Every row gives full access to the course (register, quizzes, lectures, reports).
CREATE TABLE course_lecturers (
  course_id    BIGINT       NOT NULL,
  lecturer_id  BIGINT       NOT NULL,
  added_at     TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (course_id, lecturer_id),
  CONSTRAINT fk_cl_course   FOREIGN KEY (course_id)   REFERENCES courses(id)   ON DELETE CASCADE,
  CONSTRAINT fk_cl_lecturer FOREIGN KEY (lecturer_id) REFERENCES lecturers(id),
  KEY idx_cl_lecturer (lecturer_id)
) ENGINE=InnoDB;

-- Every existing course keeps its owner as its lecturer.
INSERT INTO course_lecturers (course_id, lecturer_id)
  SELECT c.id, c.lecturer_id FROM courses c;

-- The old owner column now only records who created the course. It decides nothing.
ALTER TABLE courses RENAME COLUMN lecturer_id TO created_by;

-- The usual room. A lecture can still open in any venue. Deleting the venue clears it.
ALTER TABLE courses
  ADD COLUMN venue_id BIGINT NULL AFTER term,
  ADD CONSTRAINT fk_course_venue FOREIGN KEY (venue_id) REFERENCES venues(id) ON DELETE SET NULL;
