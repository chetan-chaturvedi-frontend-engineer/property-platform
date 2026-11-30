-- Rollback for db/migration/V202611301000__create_device_tokens.sql.
--   psql -v ON_ERROR_STOP=1 -1 -h localhost -U property_user -d property_app -f <this file>
-- Drops the device tokens; the app registers them again after the next start.

SET LOCAL lock_timeout = '5s';

DROP TABLE IF EXISTS device_tokens;

DELETE FROM flyway_schema_history WHERE version = '202611301000';
