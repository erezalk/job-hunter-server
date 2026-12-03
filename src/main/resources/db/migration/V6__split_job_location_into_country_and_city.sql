-- Job location split: the single free-text jobs.location becomes two
-- independent, optional free-text fields, country and city.
--
-- Every existing location value is kept, exactly as stored, as the job's
-- city: the column is renamed, so no row is read, rewritten or interpreted
-- (no normalization, no guessing which values are countries) and updated_at
-- is untouched. country starts empty (NULL) for every existing job. Cleaning
-- up the migrated values is a separate, later step.
ALTER TABLE jobs RENAME COLUMN location TO city;

ALTER TABLE jobs ADD COLUMN country VARCHAR(255);
