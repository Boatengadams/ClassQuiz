-- B63: limits the admin can change without a deploy. Only changed settings have a row; everything else uses the
-- default in code (or the server's configuration). Every change is audited with the old and new value.
CREATE TABLE app_settings (
  name        VARCHAR(40)  NOT NULL PRIMARY KEY,
  value       INT          NOT NULL,
  updated_by  BIGINT       NOT NULL,
  updated_at  TIMESTAMP(3) NOT NULL,
  CONSTRAINT fk_setting_admin FOREIGN KEY (updated_by) REFERENCES lecturers(id)
) ENGINE=InnoDB;
