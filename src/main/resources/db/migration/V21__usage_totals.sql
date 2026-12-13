-- B42: System health. Daily totals of the B41 usage events (kept 400 days), the server's own health checks, and
-- alert state. Counts only: no analytics IDs, no accounts.

-- One row per day, event name, code and device class ('all' = every class together). `accounts` is the number
-- of distinct analytics IDs behind the row; `_active` rows count accounts with any event that day.
CREATE TABLE analytics_daily (
  day           DATE         NOT NULL,
  name          VARCHAR(40)  NOT NULL,
  code          VARCHAR(60)  NOT NULL DEFAULT '',
  device_class  ENUM('all','phone','tablet','desktop') NOT NULL,
  events        INT          NOT NULL,
  accounts      INT          NOT NULL,
  PRIMARY KEY (day, name, code, device_class)
) ENGINE=InnoDB;

-- Every 5 minutes: did the database answer within 1 s? A missing row means the server wasn't running.
CREATE TABLE health_checks (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  checked_at  TIMESTAMP(3) NOT NULL,
  ok          BOOLEAN      NOT NULL,
  db_ms       INT          NOT NULL,
  KEY idx_hc_at (checked_at)
) ENGINE=InnoDB;

CREATE TABLE health_alerts (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  rule        ENUM('spike','slow_api','health_check','push_failures') NOT NULL,
  alert_key   VARCHAR(80)  NOT NULL,
  message     VARCHAR(200) NOT NULL,
  first_at    TIMESTAMP(3) NOT NULL,
  last_at     TIMESTAMP(3) NOT NULL,
  cleared_at  TIMESTAMP(3) NULL,
  KEY idx_ha_open (rule, alert_key, cleared_at),
  KEY idx_ha_last (last_at)
) ENGINE=InnoDB;

-- When each rule last pushed to admins (at most once an hour per rule).
CREATE TABLE health_alert_pushes (
  rule            ENUM('spike','slow_api','health_check','push_failures') PRIMARY KEY,
  last_pushed_at  TIMESTAMP(3) NOT NULL
) ENGINE=InnoDB;
