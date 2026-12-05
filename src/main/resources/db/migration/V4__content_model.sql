-- =============================================================================
-- V4 — Content model: content types, fields and schema-version snapshots.
--
-- Content types, single types and components share one table, matching the
-- frontend's single `schemas[]` array. `uid` is the frontend `Schema.id`.
-- Purely additive: no previously applied migration is touched.
-- =============================================================================

CREATE TABLE content_types (
    id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    uid                varchar(64)  NOT NULL,
    api_id             varchar(64)  NOT NULL,
    name               varchar(160) NOT NULL,
    kind               varchar(20)  NOT NULL,
    icon               varchar(40),
    description        text,
    version            integer      NOT NULL DEFAULT 1,
    title_field        varchar(64),
    public_api_enabled boolean      NOT NULL DEFAULT true,
    active             boolean      NOT NULL DEFAULT true,
    legacy             jsonb,
    created_at         timestamptz  NOT NULL DEFAULT now(),
    updated_at         timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_content_types_uid UNIQUE (uid),
    CONSTRAINT uq_content_types_api_id UNIQUE (api_id),
    CONSTRAINT ck_content_types_kind CHECK (kind IN ('COLLECTION', 'SINGLE', 'COMPONENT')),
    CONSTRAINT ck_content_types_version CHECK (version >= 1)
);

CREATE INDEX idx_content_types_kind_name ON content_types (kind, name);

COMMENT ON TABLE content_types IS
    'Collection types, single types and components; uid is the frontend Schema.id.';
COMMENT ON COLUMN content_types.version IS
    'Schema version; incremented only by structural changes (see docs/API_DESIGN.md).';
COMMENT ON COLUMN content_types.uid IS
    'Stable machine identity used by relations, components and entries; immutable.';

CREATE TABLE content_type_fields (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    content_type_id uuid         NOT NULL REFERENCES content_types (id) ON DELETE CASCADE,
    key             varchar(64)  NOT NULL,
    name            varchar(160) NOT NULL,
    type            varchar(32)  NOT NULL,
    required        boolean      NOT NULL DEFAULT false,
    localized       boolean      NOT NULL DEFAULT false,
    help            text,
    options         jsonb,
    target_uid      varchar(64),
    cardinality     varchar(8),
    min_value       numeric(20, 6),
    max_value       numeric(20, 6),
    min_length      integer,
    max_length      integer,
    precision       integer,
    multiple        boolean      NOT NULL DEFAULT false,
    component_uid   varchar(64),
    component_uids  jsonb,
    media_types     jsonb,
    public_read     boolean      NOT NULL DEFAULT true,
    position        integer      NOT NULL,
    legacy          jsonb,
    CONSTRAINT uq_content_type_fields_key UNIQUE (content_type_id, key),
    CONSTRAINT ck_content_type_fields_type CHECK (type IN (
        'Text', 'Textarea', 'Rich Text', 'Number', 'Decimal', 'Boolean', 'Date', 'DateTime',
        'Email', 'URL', 'Color', 'Select', 'Multi-select', 'Radio', 'Checkbox', 'Media',
        'Multiple Media', 'Relation', 'JSON', 'UID', 'Component', 'Dynamic Zone')),
    CONSTRAINT ck_content_type_fields_cardinality
        CHECK (cardinality IS NULL OR cardinality IN ('one', 'many')),
    CONSTRAINT ck_content_type_fields_position CHECK (position >= 0)
);

CREATE INDEX idx_content_type_fields_component
    ON content_type_fields (component_uid) WHERE component_uid IS NOT NULL;
CREATE INDEX idx_content_type_fields_component_uids
    ON content_type_fields USING gin (component_uids);
CREATE INDEX idx_content_type_fields_target
    ON content_type_fields (target_uid) WHERE target_uid IS NOT NULL;

COMMENT ON TABLE content_type_fields IS
    'Ordered field definitions; key is the stable machine key used by Entry.data.';
COMMENT ON COLUMN content_type_fields.key IS
    'Immutable snake_case key; renaming the label never changes it.';
COMMENT ON COLUMN content_type_fields.component_uids IS
    'Dynamic Zone allowlist (Schema.id of components), stored as a JSON string array.';

CREATE TABLE content_type_versions (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    content_type_id uuid        NOT NULL REFERENCES content_types (id) ON DELETE CASCADE,
    version         integer     NOT NULL,
    snapshot        jsonb       NOT NULL,
    created_by      uuid REFERENCES users (id) ON DELETE SET NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_content_type_versions UNIQUE (content_type_id, version),
    CONSTRAINT ck_content_type_versions_version CHECK (version >= 1)
);

CREATE INDEX idx_content_type_versions_type
    ON content_type_versions (content_type_id, version DESC);

COMMENT ON TABLE content_type_versions IS
    'Append-only schema history; each row is the full API document at that version.';
