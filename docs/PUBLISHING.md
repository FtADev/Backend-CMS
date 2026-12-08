# Forma CMS — Publishing, Public Delivery and Localization

> Status: **Phase 7 implemented.** This document describes the behaviour in the
> current code; the report and known limitations are at the end.

---

## 1. Modules and boundaries

Phase 7 adds three modules to the modular monolith:

| Module | Responsibility |
| --- | --- |
| `publishing/` | Review workflow, publication state machine, immutable publication revisions and the scheduler |
| `delivery/` | Anonymous, read-only public projections of published snapshots and public locale discovery |
| `locale/` | Locale CRUD, enable/disable, direction and cycle-safe fallback-chain validation |

`publishing` calls entry, content-type and media **services/ports**; `entry` does not
depend on `publishing`. `delivery` has its own read-only JDBC repository and never
injects an admin repository or controller. Public menu and settings endpoints are not
registered in Phase 7.

Lifecycle events use Spring application events with a transactional listener. Events
are logged only after commit; persistent `activity_logs` and webhooks remain Phase 8
consumers.

---

## 2. State machine

The database stores `DRAFT`, `IN_REVIEW`, `SCHEDULED`, `PUBLISHED` and `ARCHIVED`
(`entries.status`); the API exposes the frontend strings `Draft`, `In Review`,
`Scheduled`, `Published` and `Archived`.

| Operation | Endpoint | Allowed starting status | Result |
| --- | --- | --- | --- |
| Submit for review | `POST /api/v1/admin/publishing/entries/{id}/submit` | `DRAFT` | `IN_REVIEW` |
| Approve and publish | `POST .../{id}/approve` | `IN_REVIEW` | `PUBLISHED` |
| Reject | `POST .../{id}/reject` | `IN_REVIEW` | `DRAFT`, reason persisted |
| Publish immediately | `POST .../{id}/publish` | `DRAFT`, `IN_REVIEW`, `SCHEDULED`, `PUBLISHED` | `PUBLISHED` |
| Unpublish | `POST .../{id}/unpublish` | `PUBLISHED` (or `DRAFT` with a retained snapshot: no-op) | `DRAFT` |
| Archive | `POST .../{id}/archive` | any status | `ARCHIVED` (already archived: no-op) |
| Schedule | `POST .../{id}/schedule` | `DRAFT`, `IN_REVIEW`, `SCHEDULED` | `SCHEDULED` |
| Cancel schedule | `DELETE .../{id}/schedule` | `SCHEDULED` | `DRAFT` |
| Review queue | `GET .../review-queue` | — | paged `IN_REVIEW` entries |
| Scheduled list | `GET .../scheduled` | — | paged `SCHEDULED` entries, due order |
| Manual tick | `POST .../run-scheduler` | — | `data.processed = n` in the standard envelope |

Any other combination answers `409 INVALID_STATUS_TRANSITION` with
`error.details.from` and `error.details.to` set to wire status strings.

Approval is a review decision **and** the publication operation in this workflow: an
approved entry is copied to `published_data` and becomes publicly visible immediately.
A publisher who does not need review uses `publish` directly.

### 2.1 Permissions

| Handler | Permission |
| --- | --- |
| submit | `content:update` |
| approve | `content:approve` **or** `publishing:approve` |
| reject | `publishing:approve` |
| publish | `content:publish` **or** `publishing:publish` |
| unpublish | `content:publish` |
| archive | `content:update` |
| schedule / cancel | `content:publish` |
| review queue / scheduled | `publishing:read` |
| run scheduler | `publishing:manage` |

Every handler has an explicit `@PreAuthorize`. Anonymous requests are rejected by the
security filter; authenticated requests without the authority receive `403`.

### 2.2 Self-approval

An author cannot approve their own submission using only `content:approve`. The
self-approval check requires the explicit `publishing:approve` authority. A different
reviewer with either approval authority can approve without this restriction. The
check is in the publishing service, after the row lock, so it cannot be bypassed by
calling the endpoint twice.

### 2.3 Rejection

`reject` accepts an optional `{ "reason": "..." }` body (maximum 500 characters). The
reason is stored in `entries.review_reason`, returned as `reviewReason`, and included
in the after-commit `content.rejected` lifecycle event. It is cleared by a successful
publication. Rejection itself does not change `published_data`; a previously
published snapshot remains available only if the entry is later republished, because
the public query requires `status = PUBLISHED`.

---

## 3. Snapshots and revisions

`entries.data` is the working copy. `entries.published_data` is the public snapshot.
A write to an entry changes only `data`; it never changes the current public response.

Publication performs these steps in one transaction:

1. `SELECT ... FOR UPDATE` on the entry (and a version re-check).
2. Validate the working data against the current content-type schema and locked media
   references.
3. Append an immutable `entry_versions` row with `published = true` and
   `status = 'PUBLISHED'`.
4. Copy `data` into `published_data`, set `published_at`, `published_revision` to the
   new revision number, clear `scheduled_at` and `review_reason`, and set the status to
   `PUBLISHED` with a version-checked update.
5. Emit the lifecycle event, delivered after commit.

The public response reads **only** `published_data` for rows whose status is exactly
`PUBLISHED` and whose snapshot is non-null. No delivery query selects `entries.data`.

### 3.1 Idempotency and republishing

- Publishing an already published entry whose working data equals the snapshot is a
  no-op: it returns the current view and does not append a revision.
- Publishing an already published entry whose working data differs appends a new
  published revision and replaces the snapshot. The ETag changes.
- Repeated unpublish on a draft that still retains a snapshot is a no-op; repeated
  archive on an archived entry is a no-op; repeated schedule on a scheduled entry
  reschedules it.
- Concurrent publish attempts serialize on the row lock. The second attempt sees the
  committed state and either no-ops (same data) or appends exactly one new revision
  (different data); duplicate published revisions for one transition are not created.

### 3.2 Retention

The existing last-50 revision rule is retained for draft revisions. Pruning deletes
only rows with `published = false` below the cutoff, so every publication snapshot
survives. `idx_entry_versions_published` supports the protection query and history
lookups.

---

## 4. Scheduler

`PublishingScheduler` is a Spring `@Scheduled` worker:

| Property | Default | Meaning |
| --- | --- | --- |
| `cms.publishing.scheduler-enabled` / `CMS_PUBLISHING_SCHEDULER_ENABLED` | `true` | Create the scheduler bean |
| `cms.publishing.scheduler-interval-ms` / `CMS_PUBLISHING_SCHEDULER_INTERVAL_MS` | `30000` | Fixed delay between ticks |
| `cms.publishing.scheduler-initial-delay-ms` / `CMS_PUBLISHING_SCHEDULER_INITIAL_DELAY_MS` | `5000` | Delay before the first tick |

A tick selects at most 100 due IDs (`status = SCHEDULED` and
`scheduled_at <= now()`, ordered by `scheduled_at, id`) and calls
`publishing.publishDue(id)` for each. Each ID runs in its own transaction:

1. lock the entry row (`FOR UPDATE`);
2. re-check that it is still `SCHEDULED` and still due;
3. validate and publish, appending one revision;
4. update the row with the expected version.

Cancelled, rescheduled and already-published rows therefore fail the re-check and are
skipped. Two application instances or two ticks may select the same ID, but the row
lock permits exactly one publication. A validation/runtime failure is caught per entry
and logged with the entry id and exception class only; it does not stop unrelated
entries. The manual endpoint uses the same `ManualScheduler.run()` path and returns the
count of successful publications.

The test profile disables the automatic bean; scheduler tests call the same service
directly. No Redis or external queue is used.

---

## 5. Public delivery

### 5.1 Routes

| Method | Path | Result |
| --- | --- | --- |
| GET | `/api/v1/public/content-types` | Active, public-enabled, non-component content types with public fields |
| GET | `/api/v1/public/content-types/{apiId}` | One public type definition |
| GET | `/api/v1/public/{apiId}` | Published collection page |
| GET | `/api/v1/public/{apiId}/{slug}` | One published document by slug (a `SINGLE` type returns its only published document) |
| GET | `/api/v1/public/locales` | Enabled locales only |
| GET | `/api/v1/public/menus/{uid}` | Published-entry-filtered menu for a locale |
| GET | `/api/v1/public/settings` | Public-safe settings subset |

All routes are anonymous. Menu and settings delivery were added in Phase 8.

### 5.2 Isolation and field exposure

- Only `PUBLISHED` rows with a non-null `published_data` are queried.
- Only fields with `public_read = true` are emitted. `fields=` can narrow the list;
  requesting a hidden or unknown field is `400 VALIDATION_FAILED`. The parameter cannot
  widen the allowlist.
- `populate=` accepts at most five public relation fields; each relation is capped at
  25 items and recursion is depth-bounded. Public type definitions must be enabled.
- Unknown/internal keys in the snapshot are dropped. `authorId`, timestamps of drafts,
  status, revision history, permissions and admin metadata are never emitted.
- Media references emit `{id, alt?}` and add `url`, `width`, `height` only when the
  referenced asset is non-deleted, `PUBLIC`, and stored under `public/`. Multiple-media
  arrays are capped at 25 items; private paths and URLs are never output.
- Content types that are inactive, disabled for public API access, or components are
  `404`, as are drafts, scheduled entries, archived entries and unpublished slugs. This
  prevents probing for hidden drafts.

### 5.3 Query limits

| Parameter | Contract |
| --- | --- |
| `page` | 1-based, default 1 |
| `size` | 1..100, default 25 |
| `sort` | `publishedAt`, `title`, `slug`; deterministic `id` tiebreaker |
| `fields` | comma-separated public field keys, max 50 |
| `populate` | comma-separated public relation keys, max 5 |
| `filter[field][op]` | max 10 clauses; fields must be public; `in` max 50 values; values max 500 chars |

Allowed operators are `eq`, `ne`, `in`, `gt`, `gte`, `lt`, `lte`, `contains` and
`exists`. Field names and operators are validated against the content-type schema;
values are always bound SQL parameters, and numeric comparisons use
`jsonb_typeof(...) = 'number'`. Unknown query parameters are rejected on collection
routes.

### 5.4 ETag and caching

- Published document and collection responses are `Cache-Control: public, max-age=60`.
- Document ETags are `"rev-<published_revision>-<published_at millis>"`; collection
  ETags hash the type, locale, page, sort, total and each published item's revision
  identifiers.
- `If-None-Match` matching the current ETag (or `*`) returns `304` with the same cache
  and `Content-Language` headers.
- Republishing changes the revision and timestamp, so the ETag changes. Unpublish and
  archive remove the row from the public query, so the next request is `404` rather than
  a stale `200`.
- Admin responses remain `Cache-Control: no-store`; public browser caches can retain a
  response for at most 60 seconds.

### 5.5 Locale resolution

An explicit `locale` must be configured and enabled; an unknown or disabled locale is
`404`. For a document missing in the requested locale, the service walks the locale's
fallback chain with a visited set (cycle-safe, bounded to 8 entries), then tries the
configured fallback and default locales. The first published document found is returned;
the response `Content-Language` header and document `locale` report the locale actually
served. There is no silent substitution without those fields.

Collections use the requested/default locale only; an empty collection is not replaced
by another locale. Locale fallback is not automatic translation: no translated values
are invented or copied between locales.

---

## 6. Rich-text sanitization

Rich Text, and Rich Text values nested inside components or dynamic zones, are
sanitized with **jsoup 1.18.3** when a public response is built. The allowlist is the
conservative relaxed set with images, styles, frames, embeds, forms, media, `script`,
`link` and `meta` removed and inline styles/event attributes removed. Unsafe URL
schemes are not allowed. The pass happens after reading `published_data` and never
writes back to `data`, `published_data` or `entry_versions`.

The API always returns JSON; it does not serve CMS content as HTML. Consumers still
need their own CSP and must not assume arbitrary third-party embeds are safe.

---

## 7. Locale administration

| Method | Path | Permission |
| --- | --- | --- |
| GET | `/api/v1/admin/locales` | `settings:read` |
| POST | `/api/v1/admin/locales` | `settings:update` |
| PATCH | `/api/v1/admin/locales/{code}` | `settings:update` |
| DELETE | `/api/v1/admin/locales/{code}` | `settings:update` |

The response is `{code, label, direction, fallback, enabled}`. Codes are immutable and
must match `^[a-z]{2,3}(-[A-Za-z0-9]{1,8})*$` (for example `en`, `fa-IR`, `zh-Hant`).
`direction` is exactly `ltr` or `rtl`. The fallback must exist, cannot be the locale
itself, and cannot create a cycle.

Disabling a locale leaves existing entries and their data untouched, but removes the
locale from public discovery and rejects its use for new entries/translations. A locale
cannot be deleted while entries use it, while another locale names it as fallback, or
while it is the settings default/fallback. Deletion locks the locale row and entry
creation takes a shared lock on the same row, so a concurrent create/delete cannot
commit a broken reference. `en` and `fa-IR` are preserved from Phase 5.

---

## 8. V7 migration

`V7__publishing.sql` is append-only and smaller than the original outline because V5
already added `published_data`, `published_at`, `scheduled_at`, `published_revision`,
the status constraint and the base publication indexes. V7 adds:

- `entries.review_reason varchar(500)`;
- `idx_entries_public_slug` for `(content_type_id, locale, slug)` where published;
- `idx_entries_scheduled_due` for `(scheduled_at, id)` where scheduled;
- `idx_entry_versions_published` for published revision protection;
- `idx_locales_fallback` for reverse fallback lookup;
- `ck_locales_code`, the locale-code check constraint.

No V1–V6 file was edited. The migration suite covers a clean database through V7 and a
V6 schema upgraded to V7 with published snapshots, status and revisions intact.

---

## 9. Known limitations and deferred work

1. **Public menus and settings were added in Phase 8.** They are implemented and
   permissionless by design; see `API_DESIGN.md` §10–§11 and `SECURITY.md` §11.
2. **Activity logs and webhooks are implemented.** Lifecycle events feed both the
   append-only audit trail and the durable webhook outbox in the business transaction.
3. **API-client authentication/scopes are implemented.** Public reads remain anonymous;
   a valid bearer client selects the client rate-limit bucket and must carry the route
   scope. It never authenticates an admin route.
4. **No preview endpoint.** Preview of unpublished content is not exposed on the public
   surface.
5. **ETag is derived from publication metadata, not a full content hash.** A republish
   that changes data always changes the revision/timestamp; direct database edits outside
   the API are not supported.
6. **Scheduler batch size is 100 per tick.** A backlog larger than 100 is processed over
   subsequent ticks; this is intentional to bound each tick.
7. **No distributed external lock.** Correctness comes from PostgreSQL row locks and
   version checks; it is safe with multiple application instances sharing one database,
   but there is no Redis/queue-based scheduler.
