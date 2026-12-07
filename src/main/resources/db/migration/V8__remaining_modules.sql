-- =============================================================================
-- V8 — Remaining modules: navigation, integrations and audit.
--
-- Purely additive. V1–V7 are untouched. No existing row is rewritten; the only
-- change to an existing table is a version column on the settings singleton,
-- added with a default so the seeded row and every dependent query keep working.
--
-- Secrets are never stored in plaintext: api_clients keeps only a SHA-256 of the
-- secret, and webhook_endpoints stores AES-256-GCM ciphertext (iv || ciphertext
-- || tag) whose key lives in the environment.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- Menus and nested items
-- -----------------------------------------------------------------------------
CREATE TABLE menus (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    uid         varchar(64)  NOT NULL,
    name        varchar(120) NOT NULL,
    description varchar(500),
    locale      varchar(16)  NOT NULL REFERENCES locales (code) ON DELETE RESTRICT,
    version     bigint       NOT NULL DEFAULT 0,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_menus_uid UNIQUE (uid),
    CONSTRAINT ck_menus_uid CHECK (uid ~ '^[a-z0-9][a-z0-9-]{0,63}$'),
    CONSTRAINT ck_menus_version CHECK (version >= 0)
);

CREATE INDEX idx_menus_locale ON menus (locale);

COMMENT ON TABLE menus IS
    'Localized navigation containers; the uid is the stable public identifier.';

CREATE TABLE menu_items (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    menu_id    uuid         NOT NULL REFERENCES menus (id) ON DELETE CASCADE,
    parent_id  uuid,
    label      varchar(120) NOT NULL,
    href       varchar(500),
    entry_id   uuid REFERENCES entries (id) ON DELETE SET NULL,
    position   integer      NOT NULL DEFAULT 0,
    created_at timestamptz  NOT NULL DEFAULT now(),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_menu_items_id_menu UNIQUE (id, menu_id),
    -- A parent must belong to the same menu: the composite FK makes a cross-menu
    -- parent reference impossible even for a direct SQL write.
    CONSTRAINT fk_menu_items_parent
        FOREIGN KEY (parent_id, menu_id) REFERENCES menu_items (id, menu_id)
        ON DELETE CASCADE,
    CONSTRAINT ck_menu_items_parent CHECK (parent_id IS NULL OR parent_id <> id),
    CONSTRAINT ck_menu_items_label CHECK (length(btrim(label)) > 0),
    CONSTRAINT ck_menu_items_position CHECK (position >= 0)
);

CREATE INDEX idx_menu_items_menu ON menu_items (menu_id, position, id);
CREATE INDEX idx_menu_items_parent ON menu_items (parent_id) WHERE parent_id IS NOT NULL;
CREATE INDEX idx_menu_items_entry ON menu_items (entry_id) WHERE entry_id IS NOT NULL;

COMMENT ON TABLE menu_items IS
    'Flat menu rows assembled into a bounded tree (depth <= 5) by the menu service.';

-- -----------------------------------------------------------------------------
-- API clients (bearer authentication for public reads)
-- -----------------------------------------------------------------------------
CREATE TABLE api_clients (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name         varchar(120) NOT NULL,
    description  varchar(500),
    public_id    varchar(16)  NOT NULL,
    secret_hash  char(64)     NOT NULL,
    token_prefix varchar(32)  NOT NULL,
    scopes       text[]       NOT NULL DEFAULT '{}',
    status       varchar(12)  NOT NULL DEFAULT 'ACTIVE',
    expires_at   timestamptz,
    last_used_at timestamptz,
    revoked_at   timestamptz,
    created_by   uuid REFERENCES users (id) ON DELETE SET NULL,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    updated_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_api_clients_public_id UNIQUE (public_id),
    CONSTRAINT ck_api_clients_status CHECK (status IN ('ACTIVE', 'INACTIVE', 'REVOKED')),
    CONSTRAINT ck_api_clients_public_id CHECK (public_id ~ '^[A-Za-z0-9]{12}$'),
    CONSTRAINT ck_api_clients_secret_hash CHECK (secret_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_api_clients_scopes CHECK (array_length(scopes, 1) IS NULL OR array_length(scopes, 1) <= 10)
);

CREATE INDEX idx_api_clients_status ON api_clients (status, id) WHERE status = 'ACTIVE';

COMMENT ON COLUMN api_clients.secret_hash IS
    'SHA-256 of the secret segment; the raw token is never stored or logged.';

-- -----------------------------------------------------------------------------
-- Webhook endpoints and durable deliveries
-- -----------------------------------------------------------------------------
CREATE TABLE webhook_endpoints (
    id                   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name                 varchar(120)  NOT NULL,
    url                  varchar(2048) NOT NULL,
    secret_ciphertext    bytea         NOT NULL,
    secret_prefix        varchar(32)   NOT NULL,
    events               text[]        NOT NULL DEFAULT '{}',
    enabled              boolean       NOT NULL DEFAULT true,
    last_success_at      timestamptz,
    last_failure_at      timestamptz,
    consecutive_failures integer       NOT NULL DEFAULT 0,
    created_by           uuid REFERENCES users (id) ON DELETE SET NULL,
    created_at           timestamptz   NOT NULL DEFAULT now(),
    updated_at           timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT ck_webhook_endpoints_url CHECK (url LIKE 'https://%'),
    CONSTRAINT ck_webhook_endpoints_failures CHECK (consecutive_failures >= 0),
    CONSTRAINT ck_webhook_endpoints_events
        CHECK (array_length(events, 1) IS NULL OR array_length(events, 1) <= 11),
    CONSTRAINT ck_webhook_endpoints_ciphertext CHECK (octet_length(secret_ciphertext) >= 32)
);

CREATE INDEX idx_webhook_endpoints_enabled ON webhook_endpoints (enabled) WHERE enabled;

COMMENT ON COLUMN webhook_endpoints.secret_ciphertext IS
    'AES-256-GCM output: 12-byte IV || ciphertext || 16-byte tag. Key: CMS_WEBHOOK_ENC_KEY.';

CREATE TABLE webhook_deliveries (
    id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    webhook_id         uuid        NOT NULL REFERENCES webhook_endpoints (id) ON DELETE CASCADE,
    event              varchar(64) NOT NULL,
    payload            jsonb       NOT NULL,
    status_code        integer,
    succeeded          boolean     NOT NULL DEFAULT false,
    attempt            integer     NOT NULL DEFAULT 0,
    error              varchar(500),
    duration_ms        integer,
    attempted_at       timestamptz,
    next_retry_at      timestamptz,
    claimed_until      timestamptz,
    parent_delivery_id uuid REFERENCES webhook_deliveries (id) ON DELETE SET NULL,
    created_at         timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_webhook_deliveries_attempt CHECK (attempt >= 0 AND attempt <= 5),
    CONSTRAINT ck_webhook_deliveries_status_code
        CHECK (status_code IS NULL OR (status_code >= 100 AND status_code <= 599)),
    CONSTRAINT ck_webhook_deliveries_duration
        CHECK (duration_ms IS NULL OR duration_ms >= 0),
    CONSTRAINT ck_webhook_deliveries_payload_size CHECK (pg_column_size(payload) <= 65536)
);

-- The worker claims due, unfinished rows in one SKIP LOCKED statement.
CREATE INDEX idx_webhook_deliveries_due
    ON webhook_deliveries (next_retry_at, id)
    WHERE succeeded = false;

CREATE INDEX idx_webhook_deliveries_webhook
    ON webhook_deliveries (webhook_id, attempted_at DESC NULLS LAST, id DESC);

COMMENT ON COLUMN webhook_deliveries.claimed_until IS
    'Lease taken by a worker while attempting delivery; prevents concurrent sends.';

-- -----------------------------------------------------------------------------
-- Activity log (append-only)
-- -----------------------------------------------------------------------------
CREATE TABLE activity_logs (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_user_id uuid REFERENCES users (id) ON DELETE SET NULL,
    actor_api_client_id uuid REFERENCES api_clients (id) ON DELETE SET NULL,
    actor_label   varchar(160) NOT NULL,
    action        varchar(64)  NOT NULL,
    entity_type   varchar(64),
    entity_id     varchar(64),
    summary       varchar(300),
    metadata      jsonb        NOT NULL DEFAULT '{}'::jsonb,
    ip_hash       char(64),
    request_id    varchar(64),
    created_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ck_activity_logs_action CHECK (length(btrim(action)) > 0),
    CONSTRAINT ck_activity_logs_actor
        CHECK (actor_user_id IS NULL OR actor_api_client_id IS NULL),
    CONSTRAINT ck_activity_logs_ip_hash CHECK (ip_hash IS NULL OR ip_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX idx_activity_created ON activity_logs (created_at DESC, id DESC);
CREATE INDEX idx_activity_actor ON activity_logs (actor_user_id, created_at DESC)
    WHERE actor_user_id IS NOT NULL;
CREATE INDEX idx_activity_client ON activity_logs (actor_api_client_id, created_at DESC)
    WHERE actor_api_client_id IS NOT NULL;
CREATE INDEX idx_activity_entity ON activity_logs (entity_type, entity_id);
CREATE INDEX idx_activity_action ON activity_logs (action, created_at DESC);

COMMENT ON TABLE activity_logs IS
    'Append-only audit trail. Metadata is redacted at write time; no update/delete API.';

-- -----------------------------------------------------------------------------
-- Settings optimistic locking
--
-- The singleton row keeps its typed columns; the version makes a full-document
-- PUT detectable when two administrators save concurrently.
-- -----------------------------------------------------------------------------
ALTER TABLE settings
    ADD COLUMN version bigint NOT NULL DEFAULT 0;

ALTER TABLE settings
    ADD CONSTRAINT ck_settings_version CHECK (version >= 0);
