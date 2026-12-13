-- B41: pseudonymous usage analytics. No name, index or ref number, email, token, GPS reading, IP address, full
-- user-agent, free text, answer or score is stored here.

-- The only link from an account to its analytics ID. Used to look the ID up when events arrive and to delete the
-- account's events; never returned by any route. Also holds the "Share usage data" switch (default on).
CREATE TABLE analytics_ids (
  owner_type    ENUM('STUDENT','LECTURER') NOT NULL,
  owner_id      BIGINT       NOT NULL,
  analytics_id  CHAR(32)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  share_usage   BOOLEAN      NOT NULL DEFAULT TRUE,
  created_at    TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (owner_type, owner_id),
  CONSTRAINT uq_analytics_id UNIQUE (analytics_id)
) ENGINE=InnoDB;

-- Raw events, kept 90 days (RetentionPurge).
CREATE TABLE analytics_events (
  id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
  analytics_id        CHAR(32)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  session_id          VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  name                VARCHAR(40)  NOT NULL,
  at                  TIMESTAMP(3) NOT NULL,
  received_at         TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  screen              VARCHAR(60)  NULL,
  code                VARCHAR(60)  NULL,
  duration_ms         INT          NULL,
  course_id           BIGINT       NULL,
  lecture_session_id  BIGINT       NULL,
  device_class        ENUM('phone','tablet','desktop') NOT NULL,
  os                  VARCHAR(12)  NOT NULL,
  os_major            SMALLINT     NULL,
  browser             VARCHAR(12)  NOT NULL,
  browser_major       SMALLINT     NULL,
  installed           BOOLEAN      NOT NULL,
  app_version         VARCHAR(20)  NOT NULL,
  KEY idx_ae_received (received_at),
  KEY idx_ae_name_at (name, at),
  KEY idx_ae_analytics (analytics_id)
) ENGINE=InnoDB;

-- Server-measured API time per route template and minute (no account, no ID). Buckets give p50/p95.
CREATE TABLE api_timings (
  route         VARCHAR(120) NOT NULL,
  method        VARCHAR(8)   NOT NULL,
  minute        TIMESTAMP    NOT NULL,
  status_class  TINYINT      NOT NULL,
  requests      INT          NOT NULL,
  total_ms      BIGINT       NOT NULL,
  max_ms        INT          NOT NULL,
  le_50         INT NOT NULL DEFAULT 0,
  le_100        INT NOT NULL DEFAULT 0,
  le_250        INT NOT NULL DEFAULT 0,
  le_500        INT NOT NULL DEFAULT 0,
  le_1000       INT NOT NULL DEFAULT 0,
  le_2500       INT NOT NULL DEFAULT 0,
  over_2500     INT NOT NULL DEFAULT 0,
  PRIMARY KEY (route, method, minute, status_class),
  KEY idx_at_minute (minute)
) ENGINE=InnoDB;
