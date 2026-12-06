-- =============================================================================
-- V5 — Content entries: working documents, revisions, relations and media refs.
--
-- Purely additive: V1–V4 are untouched. Entries are single-workspace rows keyed
-- to an existing content type and locale. `data` is the editable working copy;
-- `published_data` is reserved for the Phase 7 publishing snapshot. Public
-- delivery and the publishing workflow are not part of this migration.
-- =============================================================================

-- ---------------------------------------------------------------------------
-- Locales (frontend `Locale` contract). Phase 7 adds locale management; Phase 5
-- needs the table so entries can validate their locale against real data.
-- ---------------------------------------------------------------------------
CREATE TABLE locales (
    code          varchar(16) PRIMARY KEY,
    label         varchar(80) NOT NULL,
    direction     varchar(3)  NOT NULL DEFAULT 'ltr',
    fallback_code varchar(16) REFERENCES locales (code) ON DELETE SET NULL,
    enabled       boolean     NOT NULL DEFAULT true,
    position      integer     NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_locales_direction CHECK (direction IN ('ltr', 'rtl')),
    CONSTRAINT ck_locales_fallback CHECK (fallback_code IS NULL OR fallback_code <> code),
    CONSTRAINT ck_locales_position CHECK (position >= 0)
);

CREATE INDEX idx_locales_position ON locales (position, code);

COMMENT ON TABLE locales IS
    'Workspace locales; matches the frontend Locale contract. Locale CRUD is Phase 7.';

INSERT INTO locales (code, label, direction, fallback_code, enabled, position) VALUES
    ('en',    'English', 'ltr', NULL, true, 0),
    ('fa-IR', 'Persian', 'rtl', 'en', true, 1);

-- ---------------------------------------------------------------------------
-- Entries
-- ---------------------------------------------------------------------------
CREATE TABLE entries (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    content_type_id     uuid         NOT NULL REFERENCES content_types (id) ON DELETE RESTRICT,
    translation_group_id uuid        NOT NULL,
    locale              varchar(16)  NOT NULL REFERENCES locales (code) ON DELETE RESTRICT,
    slug                varchar(200),
    title               varchar(300) NOT NULL,
    status              varchar(20)  NOT NULL DEFAULT 'DRAFT',
    data                jsonb        NOT NULL DEFAULT '{}'::jsonb,
    published_data      jsonb,
    published_at        timestamptz,
    scheduled_at        timestamptz,
    published_revision  integer,
    author_id           uuid REFERENCES users (id) ON DELETE SET NULL,
    created_by          uuid REFERENCES users (id) ON DELETE SET NULL,
    updated_by          uuid REFERENCES users (id) ON DELETE SET NULL,
    version             bigint       NOT NULL DEFAULT 0,
    created_at          timestamptz  NOT NULL DEFAULT now(),
    updated_at          timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ck_entries_status CHECK (status IN
        ('DRAFT', 'IN_REVIEW', 'SCHEDULED', 'PUBLISHED', 'ARCHIVED')),
    CONSTRAINT ck_entries_version CHECK (version >= 0),
    CONSTRAINT uq_entries_translation UNIQUE (translation_group_id, locale)
);

CREATE UNIQUE INDEX uq_entries_slug
    ON entries (content_type_id, locale, slug) WHERE slug IS NOT NULL;
CREATE INDEX idx_entries_type_locale_status
    ON entries (content_type_id, locale, status);
CREATE INDEX idx_entries_type_updated
    ON entries (content_type_id, updated_at DESC, id DESC);
CREATE INDEX idx_entries_author ON entries (author_id) WHERE author_id IS NOT NULL;
CREATE INDEX idx_entries_translation_group ON entries (translation_group_id);
CREATE INDEX idx_entries_published
    ON entries (published_at DESC) WHERE status = 'PUBLISHED';
CREATE INDEX idx_entries_schedule
    ON entries (scheduled_at) WHERE status = 'SCHEDULED';
CREATE INDEX idx_entries_data_gin ON entries USING gin (data jsonb_path_ops);

COMMENT ON TABLE entries IS
    'Content entries; data is the working JSONB document keyed by content_type_fields.key.';
COMMENT ON COLUMN entries.translation_group_id IS
    'Stable document identity shared by all locale versions of one entry.';
COMMENT ON COLUMN entries.published_data IS
    'Reserved for the Phase 7 publishing snapshot; never written in Phase 5.';
COMMENT ON COLUMN entries.version IS
    'JPA @Version optimistic lock; stale writes return 409 CONCURRENT_MODIFICATION.';

-- ---------------------------------------------------------------------------
-- Immutable entry revisions
-- ---------------------------------------------------------------------------
CREATE TABLE entry_versions (
    id             uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    entry_id       uuid        NOT NULL REFERENCES entries (id) ON DELETE CASCADE,
    version        integer     NOT NULL,
    schema_version integer     NOT NULL,
    data           jsonb       NOT NULL,
    status         varchar(20) NOT NULL,
    published      boolean     NOT NULL DEFAULT false,
    created_by     uuid REFERENCES users (id) ON DELETE SET NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    note           varchar(200),
    CONSTRAINT uq_entry_versions UNIQUE (entry_id, version),
    CONSTRAINT ck_entry_versions_version CHECK (version >= 1)
);

CREATE INDEX idx_entry_versions_entry
    ON entry_versions (entry_id, version DESC);

COMMENT ON TABLE entry_versions IS
    'Append-only entry history. Phase 5 snapshots every create/update; publishing adds published=true rows later.';
COMMENT ON COLUMN entry_versions.schema_version IS
    'content_types.version at the time the revision was written.';

-- ---------------------------------------------------------------------------
-- Derived relation index (validated against fields and target types on write)
-- ---------------------------------------------------------------------------
CREATE TABLE entry_relations (
    source_entry_id uuid        NOT NULL REFERENCES entries (id) ON DELETE CASCADE,
    field_key       varchar(64) NOT NULL,
    target_entry_id uuid        NOT NULL REFERENCES entries (id) ON DELETE RESTRICT,
    position        integer     NOT NULL,
    target_type_uid varchar(64) NOT NULL,
    PRIMARY KEY (source_entry_id, field_key, position),
    CONSTRAINT ck_entry_relations_position CHECK (position >= 0)
);

CREATE INDEX idx_entry_relations_target ON entry_relations (target_entry_id);
CREATE INDEX idx_entry_relations_field ON entry_relations (field_key);

COMMENT ON TABLE entry_relations IS
    'Derived from Relation field values; replaced atomically with each entry write.';

-- ---------------------------------------------------------------------------
-- Derived media reference index. Phase 6 adds the FK to media_assets once the
-- table exists (non-destructive: ADD CONSTRAINT ... NOT VALID then VALIDATE).
-- ---------------------------------------------------------------------------
CREATE TABLE entry_media_refs (
    entry_id   uuid        NOT NULL REFERENCES entries (id) ON DELETE CASCADE,
    field_key  varchar(64) NOT NULL,
    asset_id   uuid        NOT NULL,
    item_index integer     NOT NULL,
    PRIMARY KEY (entry_id, field_key, item_index),
    CONSTRAINT ck_entry_media_refs_index CHECK (item_index >= 0)
);

CREATE INDEX idx_entry_media_refs_asset ON entry_media_refs (asset_id);

COMMENT ON TABLE entry_media_refs IS
    'Media ids referenced by entry data; FK to media_assets is added in Phase 6.';
