-- =============================================================================
-- V2 — Authentication tokens.
--
-- Refresh tokens are stored only as SHA-256 hashes; the raw value lives in an
-- HttpOnly cookie. Revoked rows are retained for reuse detection and audit.
-- =============================================================================

CREATE TABLE refresh_tokens (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    family_id       uuid        NOT NULL,
    token_hash      varchar(64) NOT NULL,
    parent_id       uuid REFERENCES refresh_tokens (id) ON DELETE SET NULL,
    replaced_by_id  uuid REFERENCES refresh_tokens (id) ON DELETE SET NULL,
    issued_at       timestamptz NOT NULL,
    expires_at      timestamptz NOT NULL,
    revoked_at      timestamptz,
    revoked_reason  varchar(32),
    ip_hash         varchar(64),
    user_agent_hash varchar(64),
    CONSTRAINT uq_refresh_tokens_hash UNIQUE (token_hash),
    CONSTRAINT ck_refresh_tokens_reason CHECK (revoked_reason IS NULL OR revoked_reason IN (
        'LOGOUT', 'ROTATED', 'REUSE_DETECTED', 'PASSWORD_CHANGED', 'ADMIN_REVOKED', 'ACCOUNT_DISABLED'))
);

CREATE INDEX idx_refresh_tokens_family ON refresh_tokens (family_id);
CREATE INDEX idx_refresh_tokens_user ON refresh_tokens (user_id, expires_at);

COMMENT ON TABLE refresh_tokens IS 'One rotation step per row; a session is a family_id.';
COMMENT ON COLUMN refresh_tokens.token_hash IS 'Hex SHA-256 of the raw cookie value; unique.';

CREATE TABLE password_reset_tokens (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash varchar(64) NOT NULL,
    expires_at timestamptz NOT NULL,
    used_at    timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_password_reset_tokens_hash UNIQUE (token_hash)
);

CREATE INDEX idx_password_reset_tokens_user ON password_reset_tokens (user_id, expires_at);

COMMENT ON TABLE password_reset_tokens IS 'Single-use, hashed, 30-minute reset tokens (no SMTP in v1).';
