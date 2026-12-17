-- One-off backfill for the badge_number and date_of_birth columns on `users`.
-- Hibernate (ddl-auto: update) adds the columns when the app starts; run this once afterwards:
--   docker exec -i quinyxfree-mysql mysql -uquinyx -pquinyx quinyxfree < db/2026-12-17-backfill-badge-number-and-dob.sql
-- Existing users get badge numbers counting up from 1 (in id order) and date of birth 2000-01-01.

SET @badge := (SELECT COALESCE(MAX(CAST(badge_number AS UNSIGNED)), 0)
               FROM users WHERE badge_number REGEXP '^[0-9]+$');

UPDATE users
SET badge_number = (@badge := @badge + 1)
WHERE badge_number IS NULL
ORDER BY id;

UPDATE users
SET date_of_birth = '2000-01-01'
WHERE date_of_birth IS NULL;
