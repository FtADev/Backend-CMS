-- =============================================================================
-- V6 — Media assets and the Phase 5 reference FK.
--
-- Additive. media_assets holds metadata only; bytes live under MEDIA_ROOT.
-- entry_media_refs gains the JSON pointer of each reference so forced draft
-- cleanup can remove exactly the value that points at an asset.
-- =============================================================================

CREATE TABLE media_assets (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    original_filename varchar(255) NOT NULL,
    storage_filename  varchar(80)  NOT NULL,
    relative_path     varchar(300) NOT NULL,
    size_bytes        bigint       NOT NULL,
    mime_type         varchar(120) NOT NULL,
    media_type        varchar(16)  NOT NULL,
    visibility        varchar(8)   NOT NULL DEFAULT 'PRIVATE',
    alt               varchar(500),
    caption           text,
    description       text,
    checksum_sha256   varchar(64)  NOT NULL,
    width             integer,
    height            integer,
    uploaded_by       uuid REFERENCES users (id) ON DELETE SET NULL,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    updated_at        timestamptz  NOT NULL DEFAULT now(),
    deleted_at        timestamptz,
    CONSTRAINT uq_media_storage_filename UNIQUE (storage_filename),
    CONSTRAINT uq_media_relative_path UNIQUE (relative_path),
    CONSTRAINT ck_media_type CHECK (media_type IN ('IMAGE', 'DOCUMENT', 'VIDEO', 'AUDIO')),
    CONSTRAINT ck_media_visibility CHECK (visibility IN ('PRIVATE', 'PUBLIC')),
    CONSTRAINT ck_media_size CHECK (size_bytes > 0),
    CONSTRAINT ck_media_checksum CHECK (checksum_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_media_dimensions CHECK (
        (width IS NULL AND height IS NULL) OR (width > 0 AND height > 0))
);

CREATE INDEX idx_media_type_created ON media_assets (media_type, created_at DESC);
CREATE INDEX idx_media_visibility_created ON media_assets (visibility, created_at DESC);
CREATE INDEX idx_media_checksum ON media_assets (checksum_sha256);
CREATE INDEX idx_media_active_created ON media_assets (created_at DESC)
    WHERE deleted_at IS NULL;

COMMENT ON TABLE media_assets IS
    'Media metadata; bytes are never stored in PostgreSQL. relative_path is under MEDIA_ROOT/{public|private}/yyyy/MM/.';
COMMENT ON COLUMN media_assets.storage_filename IS
    'Generated UUID.ext; the uploaded filename is metadata only.';
COMMENT ON COLUMN media_assets.deleted_at IS
    'Soft delete; the physical file is removed only after the deleting transaction commits.';

-- Phase 5 stored the reference index without a pointer into the JSON document.
ALTER TABLE entry_media_refs
    ADD COLUMN json_path varchar(500) NOT NULL DEFAULT '';

COMMENT ON COLUMN entry_media_refs.json_path IS
    'JSON Pointer into entries.data (for example /cover or /sections/0/fields/image).';

-- Refuse to hide pre-existing broken references. Phase 5 had no FK, so an
-- orphan means the data is already inconsistent and a human must fix it.
DO $$
DECLARE
    orphans bigint;
BEGIN
    SELECT count(*) INTO orphans
      FROM entry_media_refs r
      LEFT JOIN media_assets m ON m.id = r.asset_id
     WHERE m.id IS NULL;
    IF orphans > 0 THEN
        RAISE EXCEPTION
            'V6 cannot add the media FK: % entry_media_refs row(s) reference missing media_assets. Fix or remove those references first; the migration never deletes them silently.',
            orphans;
    END IF;
END $$;

ALTER TABLE entry_media_refs
    ADD CONSTRAINT fk_entry_media_refs_asset
    FOREIGN KEY (asset_id) REFERENCES media_assets (id)
    ON DELETE RESTRICT
    NOT VALID;

ALTER TABLE entry_media_refs
    VALIDATE CONSTRAINT fk_entry_media_refs_asset;

CREATE INDEX idx_entry_media_refs_asset_path
    ON entry_media_refs (asset_id, entry_id);
