# Forma CMS — API Design

> Status: **Implemented through Phase 8; reviewed in Phase 10.** Endpoints marked
> *(P4)*…*(P8)* are implemented. This document is the backend contract; the generated
> `docs/openapi.json` is exported from the running application by `OpenApiIT`.

---

## 1. Conventions

| Topic | Rule |
| --- | --- |
| Base paths | `/api/v1/admin/**` (authenticated), `/api/v1/public/**` (anonymous, published only) |
| Media type | `application/json; charset=utf-8`; uploads `multipart/form-data` |
| JSON casing | camelCase (matches `types/content.ts`) |
| IDs | UUID strings for entries, media, roles, users, menus, webhooks, API clients. Content types, components and locales expose their stable natural key (`uid`, `code`) as `id`. |
| Timestamps | ISO-8601 UTC with `Z`, e.g. `2026-01-01T10:00:00Z` |
| Success envelope | `{ "data": …, "meta": { … } }` |
| Error envelope | `{ "error": { "code", "message", "traceId", "fields": [] } }` |
| Pagination | `?page=1&size=25&sort=updatedAt,desc`; page numbers are **1-based**, `size` capped (default 25, max 100). An unsupported sort field/direction → `400 INVALID_SORT`. |
| Filtering | documented per endpoint; unknown parameter → `400 UNKNOWN_PARAMETER` |
| Idempotency | No generic `Idempotency-Key`; unique constraints, row locks and version checks make retries safe where documented. Webhook redelivery is an explicit new attempt. |
| Concurrency | entries, menus and settings expose a numeric `version`; stale writes answer `409 CONCURRENT_MODIFICATION`. Entry updates also accept `If-Match` as a numeric version. |
| Caching | admin: `Cache-Control: no-store`; public: `public, max-age=60` + `ETag` on content, menus and settings |
| Tracing | every response carries `X-Request-ID` (echoed or generated) |

Page metadata: `{ page, size, totalElements, totalPages, hasNext, requestId, timestamp }`.

---

## 2. Error codes

| HTTP | Code | When |
| --- | --- | --- |
| 400 | `VALIDATION_FAILED` | Bean Validation on the request |
| 400 | `UNKNOWN_FIELD`, `UNKNOWN_PARAMETER`, `INVALID_SORT` | Bad query input |
| 400 | `VALIDATION_FAILED` (with `fields[]`) | Phase 7 public field/populate/filter/sort limits exceeded |
| 400 | `INVALID_RESET_TOKEN`, `RESET_TOKEN_EXPIRED` | Password reset |
| 401 | `UNAUTHORIZED`, `INVALID_CREDENTIALS`, `TOKEN_STALE`, `ACCOUNT_DISABLED`, `INVALID_REFRESH_TOKEN`, `TOKEN_ALREADY_ROTATED`, `REFRESH_TOKEN_REUSED`, `REFRESH_TOKEN_EXPIRED` | Auth |
| 403 | `ACCESS_DENIED`, `CSRF_TOKEN_INVALID`, `CSRF_ORIGIN_MISMATCH`, `SELF_MODIFICATION_FORBIDDEN` | Authorization |
| 404 | `NOT_FOUND` | Missing or invisible (drafts on public API) |
| 409 | `CONFLICT`, `CONCURRENT_MODIFICATION`, `DUPLICATE_KEY`, `FIELD_KEY_IMMUTABLE`, `FIELD_TYPE_IMMUTABLE`, `FIELD_REMOVAL_FORBIDDEN`, `INVALID_STATUS_TRANSITION`, `MEDIA_IN_USE`, `ROLE_IN_USE` | Domain conflict |
| 413 | `PAYLOAD_TOO_LARGE`, `ENTRY_TOO_LARGE` | Size |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Upload MIME/extension mismatch |
| 422 | `ENTRY_VALIDATION_FAILED`, `SCHEMA_INVALID`, `COMPONENT_CYCLE`, `COMPONENT_DEPTH_EXCEEDED` | Domain rules |
| 429 | `RATE_LIMITED`, `ACCOUNT_TEMPORARILY_LOCKED` | Limits |
| 500 | `INTERNAL_ERROR` | Unexpected (message is generic) |

`fields[]` entries: `{ "path": "data.title", "code": "REQUIRED", "message": "Title is required" }`.

---

## 3. Authentication — `/api/v1/auth`

| Method | Path | Auth | Description |
| --- | --- | --- | --- |
| POST | `/login` | anon | `LoginRequest {email, password}` → `AuthSessionResponse {user}`, sets `forma_at`/`forma_rt` |
| POST | `/refresh` | refresh cookie | Rotates tokens and sets new cookies; `204`; `401` codes per SECURITY.md §7 |
| POST | `/logout` | refresh cookie | Revokes the family, clears cookies, `204` always |
| GET | `/me` | access cookie | `CurrentUserResponse {id,name,email,role{id,name},permissions{module:action[]}}` |
| GET | `/csrf` | anon | Sets `XSRF-TOKEN`, returns `{ token, headerName }` |
| GET | `/permissions` | authenticated | `{ modules: [{id,label,actions:[{id,label}]}] }` — the matrix the dashboard renders |
| POST | `/change-password` | access cookie + CSRF | `{currentPassword,newPassword}`; `204`; revokes all sessions and clears cookies |
| POST | `/forgot-password` | anon | `{email}` → `202` with no body, always (account existence is not revealed) |
| POST | `/reset-password` | anon | `{token,password}` → `204`; single-use token, 30-minute TTL; revokes every session of the user in the same transaction |

`AuthSessionResponse.user` = `UserResponse` (never contains a hash).

---

## 4. Users and roles

### Users — `/api/v1/admin/users`

| Method | Path | Permission | Notes |
| --- | --- | --- | --- |
| GET | `/` | `users:read` | `?search=&roleId=&active=&page=1&size=25&sort=createdAt,desc`; `search` matches name or email, `roleId` is a role **code**; sortable: `name`, `email`, `active`, `createdAt`, `updatedAt`, `lastLoginAt` |
| GET | `/{id}` | `users:read` | |
| POST | `/` | `users:create` | `CreateUserRequest {name,email,password?,roleId}` → `201` + `Location`. Without a password an unusable hash is stored and a single-use activation token is generated. The token is returned as `activationToken` only where `cms.security.reset.expose-token=true` (dev/test), never in prod. |
| PATCH | `/{id}` | `users:update` | `{name?, email?, roleId?, active?}`. Changing the role bumps `token_version` (the old access token becomes `401 TOKEN_STALE`; refresh picks up the new role). Deactivation also revokes every refresh family. |
| DELETE | `/{id}` | `users:delete` | soft delete: `active=false`, `token_version` bumped, sessions revoked; `204` |
| POST | `/{id}/revoke-sessions` | `users:manage` | bumps `token_version` and revokes every refresh family; `204` |
| POST | `/{id}/reset-password` | `users:manage` | issues a single-use reset token; `{token?, expiresAt}` (token only with `expose-token`) |

Self-modification — changing your own role or active flag, and deleting yourself — is
rejected with `403 SELF_MODIFICATION_FORBIDDEN`. A caller may only assign a role whose
effective permissions it already holds, unless it has `roles:manage`. Role assignment to
a user is `roleId` = role code.

`UserResponse {id,name,email,roleId,roleName,active,createdAt,updatedAt,lastLoginAt}`.
Creation returns the same fields plus `activationToken` (`AdminUserResponse`).

### Roles — `/api/v1/admin/roles`

| Method | Path | Permission |
| --- | --- | --- |
| GET | `/` | `roles:read` — all roles with grants and `userCount`, presets first |
| GET | `/{code}` | `roles:read` |
| POST | `/` | `roles:create` — `{code?, name, description?, permissions: Record<module, action[]>}`; `201` + `Location` |
| PUT | `/{code}` | `roles:update` — full replacement of name, description and grants; the code is immutable |
| DELETE | `/{code}` | `roles:delete` — `409 ROLE_IN_USE` if assigned; `409 CONFLICT` for system roles |

`RoleResponse {id, name, description, permissions: {content:[…], …}, system, userCount}`
where `id` is the role's `code` — the same string the frontend stores in
`WorkspaceUser.roleId`. `code` is optional on create: when omitted it is slugified from
the name and must match `^[a-z0-9][a-z0-9-]{1,63}$`; duplicates → `409 DUPLICATE_KEY`.

Guards: unknown modules/actions → `400 VALIDATION_FAILED` with
`error.fields[].path = permissions.<module>`; a caller without `roles:manage` cannot
grant any permission it does not hold (`403 ACCESS_DENIED`); `super-admin` must keep
`roles:manage` (`409 CONFLICT`).

### Permission catalog — `/api/v1/admin/permissions`

| Method | Path | Permission |
| --- | --- | --- |
| GET | `/` | `roles:read` — `{modules:[{id,label,actions:[{id,label,key}]}]}` with 13 modules × 7 actions (91 keys) |

The catalog describes what is assignable. Mounted separately from `GET /api/v1/auth/permissions`
(which returns the same matrix to any authenticated user for the dashboard).

---

## 5. Content modeling

### Content types — `/api/v1/admin/content-types`

| Method | Path | Permission | Notes |
| --- | --- | --- | --- |
| GET | `/` | `content-types:read` | `?kind=` (`Collection Type`/`Single Type`) and `?search=`; returns full definitions — schema sizes are small |
| GET | `/{uid}` | `content-types:read` | Components answer `404` here |
| POST | `/` | `content-types:create` | `CreateContentTypeRequest`; `kind` defaults to `Collection Type` |
| PUT | `/{uid}` | `content-types:update` | replaces metadata and the full field list; `uid` is immutable |
| DELETE | `/{uid}` | `content-types:delete` | `409` when entries exist or a relation targets it |
| POST | `/{uid}/fields` | `content-types:update` | append one field (`201`) |
| PUT | `/{uid}/fields` | `content-types:update` | replace and reorder the whole field list |
| PUT | `/{uid}/fields/{key}` | `content-types:update` | update one field; a different `key` in the body → `409 FIELD_KEY_IMMUTABLE` |
| DELETE | `/{uid}/fields/{key}` | `content-types:update` | remove one field (`204`); the title field cannot be removed |
| GET | `/{uid}/versions` | `content-types:read` | schema history summaries |
| GET | `/{uid}/versions/{version}` | `content-types:read` | stored snapshot document |

```json
POST /api/v1/admin/content-types
{
  "uid": "articles",
  "apiId": "articles",
  "name": "Articles",
  "kind": "Collection Type",
  "icon": "file",
  "description": "Editorial content",
  "titleField": "title",
  "fields": [
    { "key": "title", "name": "Title", "type": "Text", "required": true, "localized": true },
    { "key": "slug",  "name": "Slug",  "type": "UID",  "required": true },
    { "key": "tags",  "name": "Tags",  "type": "Multi-select", "options": ["Design","Engineering"] },
    { "key": "author","name": "Author","type": "Relation", "target": "authors", "cardinality": "one" }
  ]
}
```

`ContentTypeResponse` mirrors the frontend `Schema` one-to-one:
`{id, name, api, kind, icon, description, version, titleField, fields[{key,name,type,
required,localized,help,options,target,cardinality,min,max,minLength,maxLength,
precision,multiple,component,components,mediaTypes,publicRead,legacy}], createdAt,
updatedAt, legacy}`.
`id` = `uid`, `api` = `apiId`, `kind` = `"Collection Type" | "Single Type" | "Component"`
(matching the frontend's string values, not the DB enum). `createdAt`/`updatedAt` are
ISO-8601 instants. `publicRead` is an additive, optional property on fields (the public
delivery allowlist); it does not conflict with `FieldDef` and defaults to `true`.
`legacy` is the frontend's `Record<string, string>` on both `Schema` and `FieldDef`: it is
stored verbatim in the schema JSONB columns, returned unchanged, included in every snapshot,
and never interpreted by the backend. It is metadata, not structure: changing it does
not bump the schema version and it is never silently dropped.

**Field configuration.** The 22 types are exactly the frontend `FIELD_TYPES`. `key` is
the immutable machine key (`^[a-z][a-z0-9_]{0,63}$`) that `Entry.data` is keyed by;
`name` is only the display label, so renaming it never changes the key. Validation is
strict and unsupported properties are rejected, not ignored:

- `options` only on `Select`/`Multi-select`/`Radio`/`Checkbox`, non-empty and unique.
- `target` only on `Relation` and must be an existing content/single type; `cardinality`
  is `one` or `many`.
- `min`/`max` only on `Number`/`Decimal`, with `min <= max` and at most 6 decimals.
- `minLength`/`maxLength` only on text-like, `Email`, `URL`, `Color` and `UID` fields.
- `precision` only on `Decimal` (0–12); `multiple` only on media fields.
- `component` only on `Component` and must be an existing component; `components` only
  on `Dynamic Zone`, non-empty and unique.
- `mediaTypes` only on media fields, values `Image`/`Document`/`Video`/`Audio`.

Duplicate field keys and unsupported configuration answer `400 VALIDATION_FAILED` or
`422 SCHEMA_INVALID` with a `fields[]` path; Persian/Unicode labels and help text are
preserved verbatim.

**Schema versioning.** Creating a schema writes version `1`. A structural change bumps
`version` and appends an immutable snapshot in `content_type_versions` in the same
transaction. Structural means: adding, removing or reordering fields; changing a field's
type, flags, options, bounds, relation/component targets, media types or `publicRead`;
changing the api id or the title field. Label-only and metadata-only edits (schema
`name`, `description`, `icon`, `legacy`; a field's `name`, `help` or `legacy`) do **not**
bump the version. Once entries exist,
field types cannot change, fields cannot be removed, and the schema cannot be deleted
(`409 FIELD_TYPE_IMMUTABLE` / `FIELD_REMOVAL_FORBIDDEN` / `CONFLICT`); adding fields is
allowed. The entries module (Phase 5) supplies the entry check through `EntryUsagePort`.

**Concurrency.** Every schema mutation first takes the same PostgreSQL transaction-level
advisory lock (`pg_advisory_xact_lock`, released on commit/rollback) and then a
pessimistic row lock on the content type. The advisory lock serialises all component
graph writers, so a write always validates the graph it will commit — two transactions
cannot jointly introduce a cycle or exceed depth 5. It also serialises the relation-
target and component deletion guards against reference creation, so a committed schema
never points at a deleted target. A failed snapshot insert rolls the whole change back.

### Components — `/api/v1/admin/components`

Same aggregate, restricted to `kind = COMPONENT`; responses use the same `Schema` shape.

| Method | Path | Permission |
| --- | --- | --- |
| GET | `/` | `components:read` — `?search=` |
| GET | `/{uid}` | `components:read` |
| POST | `/` | `components:create` |
| PUT | `/{uid}` | `components:update` |
| PUT | `/{uid}/fields` | `components:update` — replace and reorder fields |
| DELETE | `/{uid}` | `components:delete` — `409 CONFLICT` while a schema field references it |
| GET | `/{uid}/usage` | `components:read` — content types/fields referencing it |

**Reference rules.** A component may nest other components through `Component` and
`Dynamic Zone` fields. Before persisting, the whole reference graph is rebuilt and
checked: a direct self-reference, a two-node cycle or any indirect cycle is rejected with
`422 COMPONENT_CYCLE`; a chain deeper than **5 components** (a content type's component
field is level 1) is rejected with `422 COMPONENT_DEPTH_EXCEEDED`. The same depth check
runs when a content type references a component. References must already exist, so
components are created bottom-up.

`GET /components/{uid}/usage` returns one row per referencing field:

```json
{ "component": "seo",
  "usages": [{ "contentType": "articles", "contentTypeName": "Articles",
               "kind": "Collection Type", "field": "seo", "fieldName": "SEO",
               "mode": "component" }] }
```
`mode` is `component` or `dynamic-zone`; the query is a single statement (no N+1).

---

## 6. Entries — `/api/v1/admin/entries`

| Method | Path | Permission | Notes |
| --- | --- | --- | --- |
| GET | `/` | `content:read` | `?type=<uid>&locale=&status=&search=&authorId=&slug=&page&size&sort=&filter[field][op]=value`; returns `PageResponse` at the root (`data`/`meta`) like the users list |
| GET | `/{id}` | `content:read` | Full working document; unknown keys are always returned, including `__`-prefixed frontend keys |
| POST | `/` | `content:create` | `CreateEntryRequest`; optional `translationGroupId` joins an existing group, otherwise a new group is created; status is always `Draft` |
| PUT | `/{id}` | `content:update` | Full replacement of editable data; requires `version` in the body and accepts an agreeing `If-Match` |
| DELETE | `/{id}` | `content:delete` | `409 CONFLICT` while another entry references it; relation and media rows cascade |
| GET | `/{id}/revisions` | `content:read` | Immutable revision summaries, newest first |
| GET | `/{id}/revisions/{version}` | `content:read` | One historical snapshot including schema version and data |
| GET | `/{id}/relations` | `content:read` | Outgoing relations with target type/title/locale |
| GET | `/{id}/references` | `content:read` | Reverse lookup: entries that relate to this one (paged) |
| GET | `/{id}/translations` | `content:read` | Every locale version in the entry's translation group |
| POST | `/{id}/translations` | `content:create` | Creates a new draft in the same group; one entry per locale |

Entry writes are always draft edits: create/update accept only `Draft`, and every
lifecycle change goes through the publishing endpoints in §7. A write never touches
`published_data`, so a published snapshot remains stable until an explicit republish.
`PATCH`, duplicate and revision restore remain later work.

`EntryResponse` (mirrors the frontend `Entry` plus server metadata):

```json
{
  "id": "0f1e…",
  "type": "articles",
  "title": "A Guide to Modern Design",
  "status": "Draft",
  "authorId": "7f2a…",
  "locale": "en",
  "createdAt": "2025-10-01T09:15:00Z",
  "updatedAt": "2026-01-01T10:00:00Z",
  "data": { "title": "…", "slug": "a-guide-to-modern-design" },
  "slug": "a-guide-to-modern-design",
  "translationGroupId": "9c3d…",
  "version": 7,
  "publishedAt": "2025-12-20T08:00:00Z",
  "scheduledAt": null,
  "publishedRevision": 4,
  "hasUnpublishedChanges": true
}
```

`hasUnpublishedChanges` is computed as `status = PUBLISHED AND data <> published_data`
(or status ≠ PUBLISHED with a `published_data` present) so the editor can show the
"published version stays unchanged" state.

Status values on the wire are the frontend's strings: `Draft`, `In Review`,
`Scheduled`, `Published`, `Archived` (DB stores `DRAFT`… and the mapper converts).
Create/update still accept only `Draft`; use §7 for transitions.

### Entry data rules (Phase 5)

- `data` is validated against the content type's current fields; unknown keys are
  preserved verbatim (they are never dropped or normalised).
- `title` is derived from the schema's `titleField` on every write; `slug` is derived
  from the first `UID` field and is unique per type + locale when present.
- `FieldValueValidator` covers all 22 frontend types: required/empty, text lengths,
  number/decimal bounds and precision, dates, email/URL/colour, options,
  multi-value configuration, relation existence and target type, components, dynamic
  zones (depth ≤ 5) and media reference shape. Errors use
  `422 ENTRY_VALIDATION_FAILED` with `error.fields[]` paths such as `data.title`.
- The JSON document is capped by `cms.entries.max-data-bytes` (default `1MB` = 1 MiB
  = 1048576 bytes; override with `CMS_MAX_ENTRY_BYTES`); an
  oversized body answers `413 ENTRY_TOO_LARGE` before any row is written.
- Each create/update writes an immutable `entry_versions` row with the entry data, the
  content-type version and the author. Retention is the latest 50 revisions.
- Updates use `version` (`409 CONCURRENT_MODIFICATION` when stale) and lock the entry
  row, so relation, media and revision rows are replaced atomically with the document.

### Localization groups

Every entry has a `translationGroupId`. All locale versions of one document share it
and `(translation_group_id, locale)` is unique. `POST /{id}/translations` adds a locale
version; the frontend's slug-based matching is not used as the relationship. Locale
values are validated against the `locales` table (Phase 5 seeds `en` and `fa-IR`).

### Relations and media references

Relation field values are validated against the configured target content type and
cardinality, then mirrored into `entry_relations` in the same transaction. Reverse
lookup reads that table. Deleting a referenced entry is `409`; deleting a source entry
cascades its relation and media rows.

Media field values are mirrored into `entry_media_refs` (asset UUID + item index). The
reference shape (`{id, alt?}`) and `mediaTypes` configuration are validated first; entry
writes then lock and check the real `media_assets` row, rejecting missing/soft-deleted
assets (`MEDIA_ASSET_NOT_FOUND`) and actual-kind mismatches (`MEDIA_TYPE_NOT_ALLOWED`)
with `422 ENTRY_VALIDATION_FAILED`. `V6` adds the FK and does not change the entry API.

### Entry filtering (admin)

`filter[<fieldKey>][<op>]=<value>` with `op ∈ eq, ne, in, gt, gte, lt, lte, contains,
exists`; only fields declared on the type; at most 10 clauses, `in` at most 50 values.
Implemented with parameterized native JSONB access (`data ->> ?`), never string-built
paths or identifiers. Numeric comparisons are guarded with `jsonb_typeof(...) = 'number'`.
Filters require `?type=<uid>`; an unknown field/operator or non-numeric comparison operand
answers `400 INVALID_FILTER`. Sort fields are allowlisted (`title`, `status`, `slug`,
`createdAt`, `updatedAt`, `publishedAt`) with `id` as a deterministic tiebreaker.

---

## 7. Publishing — `/api/v1/admin/publishing`

| Method | Path | Permission | Notes |
| --- | --- | --- | --- |
| POST | `/entries/{id}/submit` | `content:update` | `Draft → In Review` |
| POST | `/entries/{id}/approve` | `content:approve` or `publishing:approve` | `In Review → Published`; self-approval requires `publishing:approve` |
| POST | `/entries/{id}/reject` | `publishing:approve` | `In Review → Draft`, optional `{reason}` (persisted in `entries.review_reason` and the lifecycle event) |
| POST | `/entries/{id}/publish` | `content:publish` or `publishing:publish` | `Draft|In Review|Scheduled → Published` |
| POST | `/entries/{id}/unpublish` | `content:publish` | `Published → Draft`; snapshot retained |
| POST | `/entries/{id}/archive` | `content:update` | `* → Archived` (from Published also hides it publicly) |
| POST | `/entries/{id}/schedule` | `content:publish` | `{scheduledAt}` ISO instant; must be in the future |
| DELETE | `/entries/{id}/schedule` | `content:publish` | `Scheduled → Draft` |
| GET | `/review-queue` | `publishing:read` | entries `status = IN_REVIEW`, paged, with type/author/locale |
| GET | `/scheduled` | `publishing:read` | entries `status = SCHEDULED`, ordered by `scheduledAt` |
| POST | `/run-scheduler` | `publishing:manage` | manual tick (ops/debug); returns the standard envelope with `data.processed = n` |

Every transition is a single transaction. The service first takes `SELECT … FOR UPDATE`
on the entry, then applies a version-checked update, so a double click or a scheduler
race cannot apply twice. `publish` is idempotent when the working data already equals
the published snapshot; otherwise a republish appends a new published revision. Invalid
transition → `409 INVALID_STATUS_TRANSITION` with
`{ "from": "Draft", "to": "Published" }` in `error.details`. `unpublish` on an
already-draft entry that still has a snapshot is an idempotent no-op; `archive` on an
already-archived entry is also a no-op. An empty rejection body is allowed.

---

## 8. Media — `/api/v1/admin/media`

| Method | Path | Permission | Notes |
| --- | --- | --- | --- |
| GET | `/` | `media:read` | `?search=&mediaType=&visibility=&from=&to=&page&size&sort` |
| GET | `/{id}` | `media:read` | metadata |
| POST | `/` | `media:create` | `multipart/form-data`, part `file` (required), parts `alt`, `caption`, `description`, `visibility` |
| PATCH | `/{id}` | `media:update` | `{alt?, caption?, description?, visibility?}` |
| DELETE | `/{id}` | `media:delete` | `409 MEDIA_IN_USE` (published refs) unless `?force=true` + `media:manage` |
| GET | `/{id}/content` | `media:read` | streams bytes (used for private assets and downloads); supports `Range` |
| POST | `/{id}/replace` | `media:update` | new file, same id, metadata updated, old file removed after commit |

`MediaResponse`:

```json
{
  "id": "b41c…",
  "name": "abstract-shapes.jpg",
  "originalFilename": "abstract-shapes.jpg",
  "type": "Image",
  "sizeBytes": 1258291,
  "mimeType": "image/jpeg",
  "alt": "Architectural shapes",
  "caption": null,
  "description": null,
  "visibility": "Public",
  "url": "/media/2026/01/b41c….jpg",
  "width": 1600,
  "height": 1200,
  "createdAt": "2026-01-01T10:00:00Z",
  "updatedAt": "2026-01-01T10:00:00Z"
}
```

`name` = original filename (frontend field). `visibility` defaults to `Private` on
upload; `url` is populated only for `Public` assets and is always origin-relative or
built from `cms.storage.public-base-url`; absolute filesystem paths are never returned.
`type` is the frontend's `MediaKind` string (`Image|Document|Video|Audio`).

Uploads respond `201` with `Location: /api/v1/admin/media/{id}`. Rejections:
`413 PAYLOAD_TOO_LARGE`, `415 UNSUPPORTED_MEDIA_TYPE` (extension/magic mismatch),
`400 VALIDATION_FAILED` (empty file, unsupported metadata). The effective size limit is
the workspace `maxUploadMb` setting with `cms.media.max-upload-mb` as fallback, under the
servlet multipart outer limit. The exact supported extension/MIME matrix and filesystem
layout are in [MEDIA.md](MEDIA.md).

`PATCH` is partial: absent fields are unchanged, `null`/blank clears alt/caption/
description, and changing `visibility` moves the file between the private and public
subtrees before the response is returned. `DELETE` answers `409 MEDIA_IN_USE` for any
draft reference; `?force=true` additionally requires `media:manage`, removes only draft
JSON pointers and derived rows, and never changes immutable revisions. Published
references (including `published_data`) always block.

`GET /{id}/content` streams with `Accept-Ranges: bytes`, `X-Content-Type-Options:
nosniff`, a safe `Content-Disposition`, and answers `206`/`416` for a single range or an
invalid range. Private assets are never mapped to Nginx; only public assets have a
`url`. The list endpoint accepts `mediaType` (and the `type` alias) plus `from`/`to`
ISO-8601 instants, paging, search and an allowlisted sort (`name`, `createdAt`,
`updatedAt`, `sizeBytes`, `type`, `visibility`).

---

## 9. Locales — `/api/v1/admin/locales`

| Method | Path | Permission |
| --- | --- | --- |
| GET | `/` | `settings:read` |
| POST | `/` | `settings:update` — `{code,label,direction,fallback,enabled}` |
| PATCH | `/{code}` | `settings:update` |
| DELETE | `/{code}` | `settings:update` — `409` if used by entries/menus or if it is the default |

`LocaleResponse` matches the frontend `Locale` exactly:
`{code, label, direction, fallback, enabled}` (`direction` is `"ltr"`/`"rtl"`).
`code` is immutable and matches `^[a-z]{2,3}(-[A-Za-z0-9]{1,8})*$` (for example `en`,
`fa-IR`). `direction` is exactly `ltr` or `rtl`. `fallback` must name an existing locale,
cannot point at itself, and the resulting chain cannot contain a cycle. Disabling a
locale keeps existing entries and removes the locale from new-entry selection and from
`/public/locales`. Deletion is rejected while entries use the locale, while another
locale names it as fallback, or while it is the settings default/fallback. Phase 5 seeds
`en` and `fa-IR`; Phase 7 adds administration without rewriting those rows.

---

## 10. Menus — `/api/v1/admin/menus`

| Method | Path | Permission |
| --- | --- | --- |
| GET | `/` | `menus:read` (`?locale=`) |
| GET | `/{uid}` | `menus:read` |
| POST | `/` | `menus:create` — `{uid?, name, description?, locale, items[]}` |
| PUT | `/{uid}` | `menus:update` — full update; present fields replace, `items` replaces the tree |
| DELETE | `/{uid}` | `menus:delete` |
| PUT | `/{uid}/items` | `menus:update` — tree-only update |

`MenuResponse {id, uid, name, description, locale, items, updatedAt, version}` where `items`
is the frontend's nested `MenuItem[]` (`{id,label,href,entryId?,children[]}`) — flat rows
assembled into a tree by the mapper. `entryId` is an optional additive binding to an entry.

Rules enforced by the service (all inside the write transaction):

- `uid` is stable and unique (`^[a-z0-9][a-z0-9-]{1,62}$`); it is not changed by PUT.
- `locale` must be an enabled locale on create/update. Disabling a locale later keeps the
existing menu readable; it is never silently deleted.
- Depth ≤ 5, at most 500 items, no cycles, no duplicate item ids. A client-supplied id that
is not a UUID is replaced server-side; ids must be unique within the submitted tree.
- Labels ≤ 120, hrefs ≤ 500 and limited to a relative path, anchor or `http(s)` URL;
`javascript:`, `data:` and control characters are rejected.
- `entryId` must reference an existing entry and cannot cross into another menu's tree.
- PUT `/{uid}` and PUT `/{uid}/items` accept an optional `version`; a stale value answers
`409 CONCURRENT_MODIFICATION`. Absent `version` still serializes through the menu row lock.
- Full-tree PUT is replacement semantics; tree-only PUT never touches name/description/locale.

Public delivery: `GET /api/v1/public/menus/{uid}?locale=` (§15).

---

## 11. Settings — `/api/v1/admin/settings`

| Method | Path | Permission |
| --- | --- | --- |
| GET | `/` | `settings:read` |
| PUT | `/` | `settings:update` (full document) |

Body/response is the frontend `WorkspaceSettings` document plus the locking version:
`{version, workspaceName, cmsName, timezone, adminEmail, defaultLocale, fallbackLocale,
maxUploadMb, pageSize, maxPageSize, previewUrlTemplate}`. PUT accepts an optional
`version`; a stale value answers `409 CONCURRENT_MODIFICATION`. Without `version` the
update is still serialized by the settings row lock.

Validation: `pageSize`/`maxPageSize` are `1..100` with `pageSize ≤ maxPageSize` (and the
system pagination cap of 100 still applies); `maxUploadMb` is positive and no larger than
the servlet `max-file-size`; `timezone` must be a valid `ZoneId`; `adminEmail` a valid
email; both locales must exist and be enabled, the fallback may not be the default's
validator-invalid self-reference or create a cycle; `previewUrlTemplate` must be an
`https` template containing `{slug}` and no credentials or host fragments that would
enable SSRF. Unknown JSON keys are ignored, so arbitrary JSON cannot write columns.
The effective `maxUploadMb` is read by the media service on every upload; workspace
settings never store secrets.

Public delivery: `GET /api/v1/public/settings` returns only
`{workspaceName, cmsName, defaultLocale, fallbackLocale, timezone}`.

---

## 12. API clients — `/api/v1/admin/api-clients`

| Method | Path | Permission | Notes |
| --- | --- | --- | --- |
| GET | `/` | `api-management:read` | |
| GET | `/{id}` | `api-management:read` | |
| POST | `/` | `api-management:create` | `{name, description?, scopes[], expiresAt?}` → `201` with `token` **once** |
| PATCH | `/{id}` | `api-management:update` | `{name?, description?, scopes?, status?, expiresAt?}` |
| POST | `/{id}/rotate` | `api-management:manage` | new secret, old hash replaced, `token` returned once |
| DELETE | `/{id}` | `api-management:delete` | sets `REVOKED`, keeps the row for audit |
| GET | `/{id}/scopes` | `api-management:read` | available scopes catalog |

```json
POST /api/v1/admin/api-clients
{ "name": "Production website",
  "description": "Read-only content delivery",
  "scopes": ["content:read", "media:read", "menus:read"],
  "expiresAt": "2027-01-01T00:00:00Z" }

201 { "data": { "id": "…", "name": "…", "scopes": […], "status": "Active",
                "tokenPrefix": "fca_7c41a0b2…", "expiresAt": "…", "lastUsedAt": null,
                "token": "fca_7c41a0b2_Xy9…" } }
```

`token` appears only in the create/rotate response, never in list/detail, and is never
logged. `tokenPrefix` matches the frontend's `tokenPrefix` field (display only).

Scope catalog: `content:read`, `content:preview`, `media:read`, `menus:read`,
`settings:read`. Enforcement on the public surface:

| Public path | Required scope |
| --- | --- |
| `/api/v1/public/menus/**` | `menus:read` |
| `/api/v1/public/settings` | `settings:read` |
| every other `/api/v1/public/**` | `content:read` |

`content:preview` is accepted by the catalog but no public route consumes it: preview of
unpublished content remains an admin-authenticated capability. `PATCH` accepts
`status` = `Active` or `Inactive`; `DELETE` sets `REVOKED` and keeps the row. Expired,
inactive, revoked or unknown clients answer `401`, a missing scope answers `403`, and a
bearer token never authenticates an admin route.

---

## 13. Webhooks — `/api/v1/admin/webhooks`

| Method | Path | Permission | Notes |
| --- | --- | --- | --- |
| GET | `/` | `webhooks:read` | includes `secretPrefix`, delivery summary |
| GET | `/{id}` | `webhooks:read` | |
| POST | `/` | `webhooks:create` | `{name,url,events[],enabled}` → `secret` returned once + `secretPrefix` |
| PATCH | `/{id}` | `webhooks:update` | `{name?,url?,events?,enabled?}` |
| DELETE | `/{id}` | `webhooks:delete` | |
| POST | `/{id}/rotate-secret` | `webhooks:manage` | new secret returned once |
| GET | `/{id}/deliveries` | `webhooks:read` | `?page&size` (max 100 stored) |
| POST | `/{id}/test` | `webhooks:manage` | sends a signed `ping` event |
| POST | `/deliveries/{deliveryId}/redeliver` | `webhooks:manage` | |

`WebhookResponse {id,name,url,events,enabled,secretPrefix,createdAt,lastSuccessAt,
lastFailureAt,deliveries:[{id,event,statusCode,succeeded,attemptedAt,error,attempt,
nextRetryAt,durationMs}],secret?}` — exactly the frontend `Webhook`/`WebhookDelivery`
shapes plus delivery detail. `secret` is present only in the create and rotate-secret
responses. `POST /{id}/test` enqueues a signed `ping` and answers `202 {deliveryId}`;
`POST /deliveries/{deliveryId}/redeliver` enqueues a new attempt linked to the original
(`parent_delivery_id`) so history is never mutated. Delivery, signing, retries and SSRF
rules are in [WEBHOOKS.md](WEBHOOKS.md).

Events: `content.created`, `content.updated`, `content.published`,
`content.unpublished`, `content.deleted`, `media.uploaded`, `media.deleted`,
`user.created`, `user.updated`, `role.updated`, `settings.updated`.

Delivery envelope sent to endpoints:

```json
{ "id": "evt_…", "type": "content.published", "occurredAt": "2026-01-01T10:00:00Z",
  "data": { "entryId": "…", "contentType": "articles", "slug": "…", "locale": "en",
            "status": "Published" } }
```

Headers: `X-Forma-Event`, `X-Forma-Delivery`, `X-Forma-Signature`.

---

## 14. Activity logs — `/api/v1/admin/activity-logs`

| Method | Path | Permission |
| --- | --- | --- |
| GET | `/` | `activity-logs:read` — `?actorId=&action=&entityType=&entityId=&from=&to=&page&size` |
| GET | `/{id}` | `activity-logs:read` |

`ActivityLogResponse {id, actorId, actorLabel, action, entityType, entityId, summary,
metadata, createdAt}`. Read-only; no create/delete endpoints (`405`). Metadata is already
redacted at write time. `size` is 1–100 (default 25); the only accepted sort field is
`createdAt` (`createdAt` or `createdAt,desc`), anything else is `400 INVALID_SORT`.
`entityId` is a string, so locale codes are valid. See [ACTIVITY_LOGS.md](ACTIVITY_LOGS.md).

---

## 15. Public API — `/api/v1/public`

| Method | Path | Description |
| --- | --- | --- |
| GET | `/content-types` | Published, public-enabled types: `{id, api, name, description, kind, fields:[public fields]}` |
| GET | `/content-types/{apiId}` | One type definition |
| GET | `/{apiId}` | Collection documents: `?locale=&page&size&sort=&fields=&populate=&filter[field][op]=` |
| GET | `/{apiId}/{slug}` | Single document by slug (or the only document for `SINGLE` types) |
| GET | `/locales` | Enabled locales |
| GET | `/menus/{uid}` | Implemented — localized menu, unpublished entry targets removed |
| GET | `/settings` | Implemented — public-safe settings subset |

Document shape:

```json
{
  "id": "0f1e…",
  "type": "articles",
  "slug": "a-guide-to-modern-design",
  "locale": "en",
  "publishedAt": "2026-01-01T10:00:00Z",
  "data": {
    "title": "A Guide to Modern Design",
    "body": "<p>…</p>",
    "cover_image": { "id": "b41c…", "alt": "…", "url": "/media/2026/01/b41c….jpg", "width": 1600, "height": 1200 },
    "author": { "id": "7f2a…", "type": "authors", "slug": "jamie-lee", "data": { "full_name": "Jamie Lee" } }
  }
}
```

- The only entry source is `entries.published_data` with `status = 'PUBLISHED'`; the
delivery module has no query that selects `entries.data`.
- `data` contains only fields with `public_read = true`, optionally narrowed by
  `fields=`. Requesting a private or unknown field is `400 VALIDATION_FAILED`; the
  parameter can never widen the allowlist. `populate=` accepts at most 5 public relation
  fields and expands at most 25 items per field; nested expansion is bounded.
- Rich Text values are sanitized with jsoup at the response boundary. Stored JSONB and
  historical revisions are not modified. Nested component and dynamic-zone rich text is
  sanitized recursively.
- Media `url` is present only for a non-deleted `PUBLIC` asset under the public subtree;
  private paths/URLs never appear. Unknown/internal keys (`__legacy*`) are dropped.
- No `status`, `authorId`, `createdBy`, revision or draft fields.
- `Cache-Control: public, max-age=60`; document `ETag` is derived from the published
  revision and publication instant, collection `ETag` from the page and its published
  revisions. `If-None-Match` answers `304` when it matches. Unpublish/archive makes the
  document `404`; republish changes the ETag.
- Locale resolution: an explicit disabled/unknown locale is `404`; a missing document in
  an enabled requested locale walks its fallback chain (cycle-safe, max 8 hops), then the
  settings fallback/default. The actual locale is returned in `Content-Language` and in
  the document's `locale`. Collections use the requested/default locale without falling
  back to a different locale for an empty result.
- Unknown type, unpublished type, unpublished document → `404 NOT_FOUND`.
- Menu delivery (`?locale=`) returns only the requested menu, applies the locale
  fallback chain, bounds depth/items and removes any item whose `entryId` is not
  `PUBLISHED` (children of a removed item are removed with it). Missing or unavailable is
  `404`. `ETag` is `"menu-<uid>-<version>"`, `Cache-Control: public, max-age=60`, and
  `Content-Language` reports the resolved locale.
- Settings delivery exposes exactly `{workspaceName, cmsName, defaultLocale,
  fallbackLocale, timezone}` — never `adminEmail`, preview template, upload or page limits.
  `ETag` is `"settings-<version>"`.
- Both routes are anonymous by default. `Authorization: Bearer fca_…` is optional: a valid
  token must carry `menus:read` / `settings:read` (403 otherwise), an invalid token is 401
  and never falls through as anonymous. Anonymous calls are limited per IP, authenticated
  calls per API client, so a request is counted once.
- `content:preview` is not consumed by any public route; unpublished preview stays
  admin-only.

---

## 16. Frontend integration mapping

### 16.1 Current contract → backend

`lib/content/repository.ts` is all-or-nothing; the backend is resource-oriented. The
adapter therefore **reads with the bulk-style calls it has** and **writes per resource**.

| Repository method | HTTP adapter behaviour | Backend endpoints |
| --- | --- | --- |
| `loadWorkspace()` | 8 parallel GETs, assembled into `WorkspaceSnapshot` | `content-types`, `components`, `entries` (all pages up to `maxPageSize`), `media`, `api-clients`, `webhooks`, `locales`, `menus`, `settings`, `roles`, `users`, `auth/me` |
| `saveSchemas(schemas)` | diff against the last loaded list → POST/PUT/DELETE per changed item | `/admin/content-types`, `/admin/components` |
| `saveEntries(entries)` | diff by `id` + `updatedAt` → POST/PUT/DELETE per changed item; per-item errors surface as one toast | `/admin/entries` (+ `/publishing/*` when `status` changes) |
| `saveApiClients(clients)` | diff → POST/PATCH/DELETE; created clients return a one-time `token` | `/admin/api-clients` |
| `saveWebhooks(hooks)` | diff → POST/PATCH/DELETE | `/admin/webhooks` |
| `saveConfig(config)` | split into four independent writes (roles, locales, menus, users) + settings PUT; only the changed slice is sent | `/admin/roles`, `/admin/locales`, `/admin/menus`, `/admin/users`, `/admin/settings` |
| `saveRole(role)` | **not persisted**: this is the local "preview as" role | none (client-only) |

Mapping rules for values:

| Frontend type | Backend representation |
| --- | --- |
| `Schema.id` | content type `uid` (string, used as `id` in responses) |
| `Schema.api` | `apiId`/`api` |
| `Schema.kind` | `"Collection Type" \| "Single Type" \| "Component"` (same strings) |
| `Entry.type` | content type `uid` |
| `Entry.status` | same PascalCase strings |
| `Entry.locale` | locale `code` |
| `Entry.data` | JSONB map keyed by field keys (identical shape) |
| `AssetRef.id` | media UUID |
| `EntryRef.{id,label,type}` | entry UUID + resolved title + content type `uid` |
| `BlockInstance.{id,component,fields}` | unchanged (`component` = component `uid`) |
| `Asset` | `MediaResponse`; `color`/`art` are presentation placeholders → `null` |
| `ApiClient` | excluding `token` (only on create/rotate) |
| `Webhook` | `secretPrefix` only; `deliveries` capped at 50 by the adapter |
| `WorkspaceUser` | `UserResponse` (`roleId` = role `code`) |
| `WorkspaceRole` | `RoleResponse` (`id` = role `code`) |
| `Locale`, `MenuDefinition`, `WorkspaceSettings` | field-for-field identical |
| `WorkspaceSnapshot.version`, `migrations` | not sent by the backend; the adapter keeps the local values for compatibility |
| `WorkspaceSnapshot.role` | client-only preview role, never sent |

### 16.2 Gaps the frontend must close (Phase 9, requires approval)

1. **Bulk writes** — `saveEntries(entries[])` cannot express per-resource outcomes or
   concurrency. The adapter can diff, but a lost update is only detectable if the
   frontend sends `version`. Required change: add `version?: number` and
   `updatedAt` passthrough on `Entry`, and a `ContentRepository` v2 with
   `createEntry/updateEntry/deleteEntry`, `saveEntryStatus`, `createContentType/…`,
   keeping `loadWorkspace()` as a bootstrap read.
2. **Media is not in the repository** — `media-library.tsx` uses `initialAssets` and
   object URLs; uploads vanish on reload. Required change: add media methods to the
   repository and switch the view to them (`listMedia`, `uploadMedia`, `updateMedia`,
   `deleteMedia`).
3. **Assets in entries** — the picker must read real assets, not the seed list.
4. **Activity logs** — currently derived from an in-memory toast log plus entries.
   Required change: read `/admin/activity-logs`.
5. **Auth** — `sign-in-view.tsx` is a prototype; replace with real `POST /auth/login`
   plus a `GET /auth/me` bootstrap and CSRF header on mutations.
6. **Role preview** — keep as a UI-only preview, clearly labelled; never send it.
7. **Translations** — the editor locates translations by matching UID slug across
   locales; the backend exposes `translationGroupId`. The adapter can keep slug
   matching, but the editor should migrate to the explicit group (Phase 9).
8. **Scheduling** — the frontend "Schedule publication" dialog collects a local
   datetime and fakes it. Required change: call `POST /publishing/entries/{id}/schedule`
   and display `scheduledAt` from the server.
9. **Workspace `version`/`migrations`** — become frontend-only concerns (or disappear).

None of these change the visual design; they are data-plumbing changes inside
`lib/content/` and the affected views.

---

## 17. Versioning policy

- `/api/v1` is frozen for the whole project. Additive changes only (new optional
  fields, new endpoints).
- Removing a field or changing semantics requires `/api/v2`.
- The frontend adapter targets `v1` and ignores unknown response fields.
- OpenAPI is generated from the code (`springdoc`) and committed as
  `docs/openapi.json` at the end of Phase 8 for frontend consumption.
