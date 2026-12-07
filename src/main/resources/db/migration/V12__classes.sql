-- B18: classes (CS1, CS2…). A class is a group of students; every course assigned to it has the class's students
-- on its register. Register rows the class added carry its id, so they can be removed again without touching rows
-- the course had already.

CREATE TABLE classes (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  name        VARCHAR(60)  NOT NULL,
  created_by  BIGINT       NOT NULL,
  created_at  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT uq_class_name UNIQUE (name),
  CONSTRAINT fk_class_creator FOREIGN KEY (created_by) REFERENCES lecturers(id)
) ENGINE=InnoDB;

-- One student of one class. A student (index number) is in at most one class. The ref ID is never returned.
CREATE TABLE class_members (
  class_id      BIGINT       NOT NULL,
  name          VARCHAR(120) NOT NULL,
  ref_id        VARCHAR(30)  NOT NULL,
  index_number  VARCHAR(30)  NOT NULL,
  added_at      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (class_id, index_number),
  CONSTRAINT uq_class_member_index UNIQUE (index_number),
  CONSTRAINT uq_class_member_ref UNIQUE (class_id, ref_id),
  CONSTRAINT fk_class_member_class FOREIGN KEY (class_id) REFERENCES classes(id) ON DELETE CASCADE,
  KEY idx_class_member_name (class_id, name)
) ENGINE=InnoDB;

CREATE TABLE class_courses (
  class_id   BIGINT       NOT NULL,
  course_id  BIGINT       NOT NULL,
  added_at   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (class_id, course_id),
  CONSTRAINT fk_class_course_class FOREIGN KEY (class_id) REFERENCES classes(id) ON DELETE CASCADE,
  CONSTRAINT fk_class_course_course FOREIGN KEY (course_id) REFERENCES courses(id) ON DELETE CASCADE,
  KEY idx_class_course_course (course_id)
) ENGINE=InnoDB;

-- Which class added a register row (NULL: added on the course itself).
ALTER TABLE register_rows
  ADD COLUMN class_id BIGINT NULL,
  ADD CONSTRAINT fk_register_class FOREIGN KEY (class_id) REFERENCES classes(id) ON DELETE SET NULL,
  ADD KEY idx_register_class (class_id, course_id, index_number);
