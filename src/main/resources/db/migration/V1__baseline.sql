-- =============================================================================
-- V1 — Baseline: extensions, identity tables, settings singleton, reference data.
--
-- Applied by Flyway only. Hibernate runs with ddl-auto=validate and never
-- creates or alters schema. Applied migrations are append-only.
-- =============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- -----------------------------------------------------------------------------
-- Roles, permissions, role grants
-- -----------------------------------------------------------------------------
CREATE TABLE roles (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code        varchar(64)  NOT NULL,
    name        varchar(120) NOT NULL,
    description varchar(500),
    system      boolean      NOT NULL DEFAULT false,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_roles_code UNIQUE (code)
);

COMMENT ON TABLE roles IS 'One role per user; presets are seeded as system roles.';

CREATE TABLE permissions (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    module     varchar(40) NOT NULL,
    action     varchar(20) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_permissions_module_action UNIQUE (module, action),
    CONSTRAINT ck_permissions_action
        CHECK (action IN ('read', 'create', 'update', 'delete', 'publish', 'approve', 'manage'))
);

COMMENT ON TABLE permissions IS 'Static catalog: 13 modules x 7 actions = 91 rows, seeded once.';

CREATE TABLE role_permissions (
    role_id       uuid NOT NULL REFERENCES roles (id) ON DELETE CASCADE,
    permission_id uuid NOT NULL REFERENCES permissions (id) ON DELETE CASCADE,
    granted_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (role_id, permission_id)
);

CREATE INDEX idx_role_permissions_permission ON role_permissions (permission_id);

-- -----------------------------------------------------------------------------
-- Users
-- -----------------------------------------------------------------------------
CREATE TABLE users (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email         varchar(320) NOT NULL,
    password_hash varchar(100) NOT NULL,
    name          varchar(120) NOT NULL,
    role_id       uuid         NOT NULL REFERENCES roles (id) ON DELETE RESTRICT,
    active        boolean      NOT NULL DEFAULT true,
    token_version integer      NOT NULL DEFAULT 0,
    last_login_at timestamptz,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    updated_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT ck_users_email_lowercase CHECK (email = lower(email)),
    CONSTRAINT ck_users_token_version CHECK (token_version >= 0)
);

CREATE INDEX idx_users_role ON users (role_id);

COMMENT ON COLUMN users.password_hash IS 'BCrypt hash; never selected by read DTOs.';
COMMENT ON COLUMN users.token_version IS 'Credential epoch embedded in access tokens; bump to revoke sessions.';

-- -----------------------------------------------------------------------------
-- Global settings (singleton)
-- -----------------------------------------------------------------------------
CREATE TABLE settings (
    id                   smallint PRIMARY KEY,
    workspace_name       varchar(120) NOT NULL,
    cms_name             varchar(80)  NOT NULL,
    timezone             varchar(64)  NOT NULL DEFAULT 'UTC',
    admin_email          varchar(320),
    default_locale       varchar(16)  NOT NULL DEFAULT 'en',
    fallback_locale      varchar(16)  NOT NULL DEFAULT 'en',
    max_upload_mb        integer      NOT NULL DEFAULT 25,
    page_size            integer      NOT NULL DEFAULT 25,
    max_page_size        integer      NOT NULL DEFAULT 100,
    preview_url_template varchar(500),
    extra                jsonb        NOT NULL DEFAULT '{}'::jsonb,
    updated_by           uuid REFERENCES users (id) ON DELETE SET NULL,
    updated_at           timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ck_settings_singleton CHECK (id = 1),
    CONSTRAINT ck_settings_page_size CHECK (page_size > 0 AND page_size <= max_page_size),
    CONSTRAINT ck_settings_max_upload CHECK (max_upload_mb > 0)
);

COMMENT ON TABLE settings IS 'Single global settings row (id = 1). Additional flags live in extra.';

-- -----------------------------------------------------------------------------
-- Reference data: 91 permissions (13 modules x 7 actions)
-- -----------------------------------------------------------------------------
INSERT INTO permissions (module, action)
SELECT m.module, a.action
FROM (VALUES
          ('content'),
          ('content-types'),
          ('components'),
          ('media'),
          ('pages'),
          ('publishing'),
          ('users'),
          ('roles'),
          ('menus'),
          ('api-management'),
          ('webhooks'),
          ('settings'),
          ('activity-logs')
     ) AS m (module)
CROSS JOIN (VALUES
          ('read'),
          ('create'),
          ('update'),
          ('delete'),
          ('publish'),
          ('approve'),
          ('manage')
     ) AS a (action)
ON CONFLICT (module, action) DO NOTHING;

-- -----------------------------------------------------------------------------
-- Reference data: preset roles
-- -----------------------------------------------------------------------------
INSERT INTO roles (code, name, description, system) VALUES
    ('super-admin', 'Super Admin',
     'Unrestricted access, including user and role management.', true),
    ('administrator', 'Administrator',
     'Full content and operations access; user and role management is reserved for super admins.', true),
    ('editor', 'Editor',
     'Creates, edits, reviews and publishes content; reads configuration.', true),
    ('author', 'Author',
     'Creates and edits content but cannot publish or change configuration.', true);

-- super-admin: every permission
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
CROSS JOIN permissions p
WHERE r.code = 'super-admin'
ON CONFLICT DO NOTHING;

-- administrator: everything except managing users and roles
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
CROSS JOIN permissions p
WHERE r.code = 'administrator'
  AND NOT (p.module IN ('users', 'roles') AND p.action = 'manage')
ON CONFLICT DO NOTHING;

-- editor
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
CROSS JOIN permissions p
JOIN (VALUES
          ('content', 'read'),
          ('content', 'create'),
          ('content', 'update'),
          ('content', 'delete'),
          ('content', 'publish'),
          ('content', 'approve'),
          ('content-types', 'read'),
          ('components', 'read'),
          ('media', 'read'),
          ('media', 'create'),
          ('media', 'update'),
          ('media', 'delete'),
          ('pages', 'read'),
          ('pages', 'create'),
          ('pages', 'update'),
          ('pages', 'delete'),
          ('pages', 'publish'),
          ('publishing', 'read'),
          ('publishing', 'approve'),
          ('menus', 'read'),
          ('settings', 'read'),
          ('activity-logs', 'read'),
          ('users', 'read'),
          ('roles', 'read')
     ) AS g (module, action) ON g.module = p.module AND g.action = p.action
WHERE r.code = 'editor'
ON CONFLICT DO NOTHING;

-- author
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
CROSS JOIN permissions p
JOIN (VALUES
          ('content', 'read'),
          ('content', 'create'),
          ('content', 'update'),
          ('content-types', 'read'),
          ('components', 'read'),
          ('media', 'read'),
          ('media', 'create'),
          ('media', 'update'),
          ('pages', 'read'),
          ('publishing', 'read')
     ) AS g (module, action) ON g.module = p.module AND g.action = p.action
WHERE r.code = 'author'
ON CONFLICT DO NOTHING;

-- -----------------------------------------------------------------------------
-- Singleton settings row
-- -----------------------------------------------------------------------------
INSERT INTO settings (id, workspace_name, cms_name, timezone, default_locale, fallback_locale)
VALUES (1, 'Forma', 'Forma CMS', 'UTC', 'en', 'en');
