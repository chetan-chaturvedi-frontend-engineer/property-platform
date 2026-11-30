-- More notification types: site visit changes, builder team changes, subscription payments and lead assignment.
-- Drops and re-creates the check constraint with the extra values; no column or data change.
-- Rollback: db/rollback/U202611301010__add_push_notification_types.sql

SET LOCAL lock_timeout = '5s';

ALTER TABLE notifications DROP CONSTRAINT chk_notifications_type;
ALTER TABLE notifications ADD CONSTRAINT chk_notifications_type
    CHECK (type IN ('site_visit_booked', 'property_status_changed', 'new_message', 'site_visit_updated',
                    'builder_team_updated', 'subscription_updated', 'lead_assigned'));
