-- Rollback for db/migration/V202611301010__add_push_notification_types.sql.
--   psql -v ON_ERROR_STOP=1 -1 -h localhost -U property_user -d property_app -f <this file>
-- Deletes the notifications of the new types (they would violate the old constraint), then restores it.

SET LOCAL lock_timeout = '5s';

DELETE FROM notifications
WHERE type IN ('site_visit_updated', 'builder_team_updated', 'subscription_updated', 'lead_assigned');

ALTER TABLE notifications DROP CONSTRAINT chk_notifications_type;
ALTER TABLE notifications ADD CONSTRAINT chk_notifications_type
    CHECK (type IN ('site_visit_booked', 'property_status_changed', 'new_message'));

DELETE FROM flyway_schema_history WHERE version = '202611301010';
