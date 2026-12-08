-- B19: metres around a venue's outline that still count as inside at check-in (indoor GPS drifts 10-40 m).
-- Existing venues get the default of 20 m.
ALTER TABLE venues ADD COLUMN margin_m SMALLINT UNSIGNED NOT NULL DEFAULT 20;
