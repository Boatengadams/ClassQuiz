-- B6: venues (lecture halls, buildings, campus areas) as WGS 84 polygons. Positions are stored as x = longitude,
-- y = latitude, the GeoJSON order; MariaDB never swaps axes, so ST_Contains(area, POINT(lng lat)) is exact.
CREATE TABLE venues (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  name        VARCHAR(120) NOT NULL,
  area        POLYGON REF_SYSTEM_ID = 4326 NOT NULL,
  created_at  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  CONSTRAINT uq_venue_name UNIQUE (name),
  SPATIAL INDEX idx_venue_area (area)
) ENGINE=InnoDB;
