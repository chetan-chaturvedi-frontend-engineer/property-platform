-- Push notification device tokens (Firebase Cloud Messaging): one row per app installation. A row belongs to the
-- login session that registered it, so logout, password reset and blocking an account stop its pushes at once, and
-- the session cleanup job removes the rows of finished sessions through the cascade.
-- Rollback: db/rollback/U202611301000__create_device_tokens.sql

SET LOCAL lock_timeout = '5s';

CREATE TABLE device_tokens (
    id         BIGSERIAL PRIMARY KEY,
    user_id    BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    session_id UUID         NOT NULL REFERENCES auth_sessions (id) ON DELETE CASCADE,
    token      VARCHAR(512) NOT NULL,
    platform   VARCHAR(10)  NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT chk_device_tokens_platform CHECK (platform IN ('android', 'ios'))
);

-- A token identifies one installation; registering it again moves it to the new user and session.
CREATE UNIQUE INDEX uq_device_tokens_token ON device_tokens (token);
-- Sending to a user (newest first when trimming); also serves the FK check when a user is deleted.
CREATE INDEX idx_device_tokens_user ON device_tokens (user_id, updated_at DESC);
CREATE INDEX idx_device_tokens_session ON device_tokens (session_id);
