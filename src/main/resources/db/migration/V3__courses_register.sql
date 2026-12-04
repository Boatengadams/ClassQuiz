-- B4: courses and each course's own student register.

-- A course offering, owned by one lecturer. (code, term) is unique across ClassQuiz.
CREATE TABLE courses (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  code         VARCHAR(20)  NOT NULL,
  title        VARCHAR(200) NOT NULL,
  description  TEXT         NULL,          -- the offering's content; scopes AI questions (B9)
  term         VARCHAR(30)  NOT NULL,
  lecturer_id  BIGINT       NOT NULL,
  created_at   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT uq_course_code_term UNIQUE (code, term),
  CONSTRAINT fk_course_lecturer FOREIGN KEY (lecturer_id) REFERENCES lecturers(id),
  KEY idx_course_lecturer (lecturer_id)
) ENGINE=InnoDB;

-- The person behind one index number. No name or ref here: those live on each course's register rows.
CREATE TABLE students (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  index_number  VARCHAR(30)  NOT NULL,
  created_at    TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT uq_student_index UNIQUE (index_number)
) ENGINE=InnoDB;

-- One row of one course's register (CSV import or by hand). Unique per course on index and on ref; the
-- same index or ref may appear on other courses. The ref ID is write-only in the API: never returned.
CREATE TABLE register_rows (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  course_id     BIGINT       NOT NULL,
  name          VARCHAR(120) NOT NULL,
  ref_id        VARCHAR(30)  NOT NULL,
  index_number  VARCHAR(30)  NOT NULL,
  created_at    TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at    TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  CONSTRAINT uq_register_index UNIQUE (course_id, index_number),
  CONSTRAINT uq_register_ref UNIQUE (course_id, ref_id),
  CONSTRAINT fk_register_course FOREIGN KEY (course_id) REFERENCES courses(id) ON DELETE CASCADE,
  KEY idx_register_course_name (course_id, name, id),
  KEY idx_register_index (index_number)
) ENGINE=InnoDB;
