-- =============================================================================
-- V7 — Publishing review metadata, public lookup indexes and locale guards.
--
-- V5 already introduced every publication column required by the Phase 7 state
-- machine (status, published_data, published_at, scheduled_at, published_revision)
-- and the partial schedule index. V7 is deliberately small: it adds the rejection
-- reason, indexes the exact public-delivery and scheduler access paths, and makes
-- locale codes/fallback lookups explicit. No existing column is recreated.
-- =============================================================================

ALTER TABLE entries
    ADD COLUMN review_reason varchar(500);

COMMENT ON COLUMN entries.review_reason IS
    'Reason supplied by the reviewer on the most recent rejection; cleared by a successful publication.';

-- Public document resolution is (content type, locale, slug) with the published
-- status filter. The existing unique slug index is broader (includes drafts).
CREATE INDEX idx_entries_public_slug
    ON entries (content_type_id, locale, slug)
    WHERE status = 'PUBLISHED' AND slug IS NOT NULL;

-- The scheduler selects due rows in scheduled_at order and uses id as a
-- deterministic tiebreaker when several entries share an instant.
CREATE INDEX idx_entries_scheduled_due
    ON entries (scheduled_at, id)
    WHERE status = 'SCHEDULED';

-- Publication revisions are retained forever, independently of the last-50
-- draft retention rule. This partial index makes that protection cheap.
CREATE INDEX idx_entry_versions_published
    ON entry_versions (entry_id)
    WHERE published;

-- Locale deletion checks both directions of the fallback graph.
CREATE INDEX idx_locales_fallback
    ON locales (fallback_code)
    WHERE fallback_code IS NOT NULL;

ALTER TABLE locales
    ADD CONSTRAINT ck_locales_code
        CHECK (code ~ '^[a-z]{2,3}(-[A-Za-z0-9]{1,8})*$');
