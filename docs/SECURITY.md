# Forma CMS — Security Specification

> Status: **Implemented through Phase 10 (final backend audit).**
> Normative: all security-relevant code must follow this document. If an
> implementation needs to deviate, this document is amended in the same change and
> the deviation is listed in the phase report.

---

## 1. Principles

1. **Deny by default.** Every endpoint requires authentication and a permission
   unless it is listed in §11.2 (public surface) or §4.2 (anonymous auth endpoints).
2. **Authorization is server-side and data-driven.** Permissions come from the
   database (roles → permission grants). No branch in the codebase says
   `if (role.equals("administrator"))`.
3. **No secret crosses the wire to JavaScript.** Tokens live in `HttpOnly` cookies.
   The only JS-readable cookie is the CSRF token, which is not a credential.
4. **One place per concern.** JWT parsing lives in `security.jwt`; cookie creation in
   `security.cookie`; all exception→HTTP mapping in `common.exception`.
5. **Fail closed.** Missing configuration (no JWT secret, no CORS list in prod) stops
   startup rather than silently disabling a control.
6. **Never log credentials.** No password, access token, refresh token, CSRF token,
   API client secret, webhook secret or Authorization header is ever logged, stored in
   the activity log, or returned in an error.

---

## 2. Threat model (summary)

| Threat | Control |
| --- | --- |
| Credential stuffing / brute force | Generic login failure, per-IP and per-account rate limit, temporary lockout with backoff, BCrypt cost 12 |
| Token theft from XSS | `HttpOnly` cookies, strict CSP on the SPA, no tokens in storage, JSON responses only |
| CSRF on cookie-authenticated writes | Double-submit CSRF token, `SameSite=Lax`, `Origin`/`Referer` verification, no state-changing GET |
| Refresh token replay | Hashed storage, single-use rotation, family-wide revocation on reuse |
| Privilege escalation | Permission checks at method level + service level; role selection from the client is ignored |
| IDOR | Every by-id admin read/write goes through the owning module's service, which applies permission and existence checks; public by-id reads only match published rows |
| Path traversal / upload abuse | Server-generated filenames, magic-byte verification, extension allowlist, path containment check, size limit, no execution |
| SSRF via webhooks | https-only, DNS resolution checked against private/loopback ranges, no redirects, short timeouts, optional host allowlist |
| SQL/JSONB injection | Parameterized queries only; JSONB filter paths from a server-side allowlist |
| Media hotlinking of private assets | Private media served only by an authenticated controller, never from the Nginx public root |
| Log leakage | Structured logging with an explicit denylist; request bodies not logged on auth routes |

Out of scope for v1: full CSP authoring for the frontend, WAF rules, DDoS mitigation,
hardware key support, SAML/OIDC federation.

---

## 3. Authentication

### 3.1 Login

- `POST /api/v1/auth/login` with `{ "email", "password" }`.
- Email is normalized (trim + lowercase) before lookup.
- Password verification is BCrypt; when the user does not exist, the service still
  performs a dummy BCrypt comparison against a fixed hash so response time does not
  reveal account existence.
- On failure: `401 INVALID_CREDENTIALS` with the message `"Invalid email or password."`
  — identical for unknown user, wrong password, and inactive user. Inactive users are
  logged in the security log with their user id.
- On success: issue access + refresh cookies, update `last_login_at`, bump nothing
  (token version unchanged), write an `AUTH_LOGIN_SUCCEEDED` activity record.
- Lockout: after 5 consecutive failures for the same email within 15 minutes, reject
  with `429 ACCOUNT_TEMPORARILY_LOCKED` for 15 minutes even with the correct password.
  Tracked in memory in Phase 2 (single instance); moved to Redis in the Redis phase.
  Failures and lockouts are logged with email hashed, never the password.

### 3.2 Passwords

- BCrypt, strength **12** (`BCryptPasswordEncoder(12)`).
- Policy: minimum 12 characters, maximum 128 (BCrypt truncates at 72 bytes — reject
  longer than 72 *bytes* with `PASSWORD_TOO_LONG` rather than silently truncating),
  must not be in a small built-in common-password denylist, must not equal the email.
- Password hashes never leave the persistence layer: `User` has no getter exposure in
  DTOs; `UserResponse` simply has no field for it.
- Password change (self): requires current password, revokes all refresh tokens,
  increments `users.token_version` (invalidates access tokens on next request).
- Password reset: `POST /auth/forgot-password` always returns `202` with an empty body;
  if the account exists, a single-use token (32 random bytes, SHA-256 stored, 30 min
  TTL) is created. Email delivery is out of scope for v1 — the token is recorded and,
  in dev, logged to the application log only when `cms.security.reset.log-tokens=true`.
  `POST /auth/reset-password` consumes the token under a `SELECT … FOR UPDATE` row lock,
  sets the new password, bumps `token_version`, and revokes every refresh-token family of
  the user — password update, token consumption and session revocation all in one
  transaction, so a reset either ends every session or changes nothing. A refresh token
  issued before the reset can never be used afterwards. Two concurrent submissions of the
  same token are serialized by the row lock: exactly one succeeds and the other is
  rejected with `INVALID_RESET_TOKEN`. The activity record is added with the Phase 8
  activity-log module.

### 3.3 Session model

- A "session" is a refresh-token **family** (`family_id`). Logging in creates a new
  family. Access tokens carry the `fam` claim so revocation can be reasoned about.
- `users.token_version` is a global credential epoch: bumped on password change,
  deactivation, or role change. Any access token with a stale `tv` is rejected
  immediately (401 `TOKEN_STALE`).

---

## 4. JWT

### 4.1 Access token

- Algorithm: **HS256**, secret ≥ 32 bytes from `CMS_JWT_SECRET` (startup fails if
  missing or shorter). Secret rotation is out of v1 scope; the property is a single
  value so a key-id mechanism can be added later without a schema change.
- TTL: **10 minutes** (`cms.security.jwt.access-ttl: PT10M`).
- Claims: `sub` (user UUID), `tv` (token version), `fam` (family UUID), `jti`
  (random UUID), `iat`, `exp`, `iss` (`forma-cms`), `aud` (`forma-admin`).
- Claims deliberately **excluded**: email, name, role names, permissions. Authorization
  data is loaded server-side per request, so a permission change takes effect without
  waiting for token expiry.
- Validation: signature, `exp` with 30 s clock skew, `iss`, `aud`, `sub` present,
  `tv` equals the current user token version, user active.
- Tokens are never placed in URLs, never in response bodies, never in `localStorage`.

### 4.2 Unauthenticated (but not public business) endpoints

| Endpoint | Notes |
| --- | --- |
| `POST /api/v1/auth/login` | Rate limited |
| `POST /api/v1/auth/refresh` | Requires the refresh cookie; CSRF-exempt (SameSite + rotation protect it) |
| `POST /api/v1/auth/logout` | Requires refresh cookie; always returns 204 |
| `POST /api/v1/auth/forgot-password` | Rate limited |
| `POST /api/v1/auth/reset-password` | Rate limited |
| `GET /api/v1/auth/csrf` | Issues the CSRF cookie |
| `GET /actuator/health` | Minimal, no details |

Everything else under `/api/v1/admin/**` is authenticated.

### 4.3 JWT validation filter

`JwtAuthenticationFilter` runs after the API-client filter:

1. Skip if the request already has an authentication (API client) or no access cookie.
2. Parse and validate the token; on any failure, do **not** authenticate and continue
   the chain (the entry point will produce 401 for protected routes). Never write a
   response body from the filter except for rate limiting.
3. Load the user + role + granted permissions through a per-request query; build
   `UsernamePasswordAuthenticationToken` with authorities `module:action`.
4. Store a `CurrentUser` principal (`id`, `email`, `roleId`, `tokenVersion`) in the
   request-scoped `SecurityContext`.

---

## 5. Authorization

### 5.1 Model

- Permission catalog: `module` × `action` where modules are the frontend's
  `PERMISSION_MODULES` (`content`, `content-types`, `components`, `media`, `pages`,
  `publishing`, `users`, `roles`, `menus`, `api-management`, `webhooks`, `settings`,
  `activity-logs`) and actions are `read`, `create`, `update`, `delete`, `publish`,
  `approve`, `manage`.
- Stored: `permissions(id, module, action)` (seeded, 91 rows) and
  `role_permissions(role_id, permission_id)`.
- A user has exactly **one** role (`users.role_id`). This mirrors the frontend's
  `WorkspaceUser.roleId` and avoids inventing a model the UI cannot display.
- `manage` implies every action on that module; `read` is implied by `create`,
  `update`, `delete`, `publish`, `approve`. Implication is computed when authorities
  are built, not stored, so a role cannot end up with contradictory grants.
- `super-admin` is seeded with all permissions. It is still just a role: nothing in
  code checks its id.

### 5.2 Enforcement points

1. **Controller**: `@PreAuthorize("hasAuthority('content:update')")` on each handler.
   This is the primary gate and is mandatory on every admin endpoint.
2. **Service**: additional context rules that a permission alone cannot express:
   - `publishing` requires `publishing:publish` **or** `content:publish` for the
     transition being attempted; approving own content requires `publishing:approve`.
   - Users cannot deactivate or change the role of their own account through the admin
     API, and cannot delete themselves (`403 SELF_MODIFICATION_FORBIDDEN`; API_DESIGN
     lists the code under 403, resolving the earlier 409 note).
   - A user may grant or assign only permissions it already holds. `roles:manage` is the
     explicit escape hatch: without it, the requested grants must be a subset of the
     caller's effective permissions, so a role containing `roles:manage` can only be
     created or assigned by a holder of `roles:manage` (prevents permission laundering).
3. **Data**: repository queries never take an authorization decision from a request
   parameter. The caller's identity comes from `CurrentUser`.
4. **Entries (Phase 5)**: every handler under `/api/v1/admin/entries` declares one of
   `content:read`, `content:create`, `content:update`, `content:delete`. Create/update
   never accept an actor id from the body; `author_id`/`created_by`/`updated_by` come
   from `CurrentUser`. Relation targets are re-checked against the database and their
   content type, so a client cannot smuggle an incompatible id into a relation row.
   Entry JSON is capped at `cms.entries.max-data-bytes` (default 1 MiB, set through
   `CMS_MAX_ENTRY_BYTES`) before
   persistence; unknown keys are preserved but never interpreted as SQL identifiers.

`@EnableMethodSecurity(prePostEnabled = true)` is configured once. Anonymous access to a
protected method results in 401, authenticated-but-unpermitted in 403, via
`RestAuthenticationEntryPoint` and `RestAccessDeniedHandler`.

### 5.3 Permission changes and revocation

- Permission changes (editing a role's grants) take effect on the next request:
  authorities are loaded per request, not from the token, and no session or token is
  touched. `PermissionChangeEffectIT` revokes and restores a grant against a live session.
- Role assignment changes bump the target user's `token_version`, so their access token
  is invalid (`401 TOKEN_STALE`) and they must refresh; refresh issues a token with the
  new role. Deactivation and `revoke-sessions` additionally revoke every refresh family.
- Role deletion is guarded: system roles cannot be deleted, and a role assigned to any
  user answers `409 ROLE_IN_USE`. The `users.role_id` foreign key is `ON DELETE RESTRICT`
  as a second line of defence.

---

## 6. Cookies

| Cookie | Value | Path | HttpOnly | Secure | SameSite | Max-Age |
| --- | --- | --- | --- | --- | --- | --- |
| `forma_at` | access JWT | `/` | yes | prod only | `Lax` | 10 min |
| `forma_rt` | refresh token (opaque) | `/api/v1/auth` | yes | prod only | `Lax` (prod: `Strict` if same-site SPA) | 14 days |
| `XSRF-TOKEN` | CSRF token (raw random) | `/` | **no** | prod only | `Lax` | session |

Rules:
- Attribute values come from `CookieProperties` (domain optional, `secure` from the
  active profile), never hardcoded per call site.
- Cookie values are set with `ResponseCookie` (no header string concatenation), and
  deletion uses the same path/domain/attributes with `Max-Age=0`.
- `forma_rt` is scoped to `/api/v1/auth` so it is not sent to content endpoints.
- No token value is ever written to a response body, log, or activity record.

---

## 7. Refresh token rotation

### 7.1 Token format and storage

- Value: `rt_` + 32 bytes from `SecureRandom`, Base64URL-encoded (no padding).
- Stored: `sha256(token)` hex in `refresh_tokens.token_hash` (unique index). The raw
  value exists only in the cookie.
- Row: `id, user_id, family_id, token_hash, parent_id, replaced_by_id, issued_at,
  expires_at, revoked_at, revoked_reason, user_agent_hash, ip_hash`.
- TTL: **14 days** from issue; rotation does not extend the family's absolute lifetime
  (`family_expires_at` on the first row's `expires_at`, enforced on every rotation).

### 7.2 Rotation algorithm (transactional)

```
on POST /auth/refresh:
  raw = cookie(forma_rt); abort 401 if missing
  hash = sha256(raw)
  begin transaction
    row = SELECT * FROM refresh_tokens WHERE token_hash = :hash FOR UPDATE
    if row is null: 401 INVALID_REFRESH_TOKEN
    if row.revoked_at is not null:
        if row.revoked_reason = ROTATED and now - row.revoked_at < 10s:
            commit; 401 TOKEN_ALREADY_ROTATED          // benign double-submit
        else:
            revoke_family(row.family_id, REUSE_DETECTED) // all rows
            commit; 401 REFRESH_TOKEN_REUSED
    if row.expires_at < now: commit; 401 REFRESH_TOKEN_EXPIRED
    user = load(row.user_id); if inactive -> revoke family; 401 ACCOUNT_DISABLED
    new = generate(); insert new row (family_id, parent_id = row.id, expires_at = family_expires_at)
    row.revoked_at = now; row.revoked_reason = ROTATED; row.replaced_by_id = new.id
  commit
  set new refresh cookie + new access token cookie
```

- **Concurrency safety**: `FOR UPDATE` on the token row serializes two tabs refreshing
  at once. The loser sees `revoked_reason = ROTATED` inside the 10-second grace window
  and gets `401 TOKEN_ALREADY_ROTATED` **without** family revocation, so a legitimate
  race does not log the user out or destroy the session; the winning response has
  already set the new cookies.
- Outside the grace window, a revoked token is treated as theft: the whole family is
  revoked, all its rows get `revoked_reason = REUSE_DETECTED`, a `SECURITY` log entry
  and an `AUTH_REFRESH_REUSE_DETECTED` activity record are written.
- Failure atomicity: the new token is inserted and the old one revoked in the same
  transaction; a cookie write failure after commit leaves a valid new row that the
  client did not receive, which is equivalent to a lost session and is recoverable by
  logging in again (documented, accepted).

### 7.3 Revocation triggers

| Event | Effect |
| --- | --- |
| Logout | Revoke the presented token's **family** |
| Logout all devices (self) | Revoke every family of the user |
| Password change / reset | Revoke every family + bump `token_version` |
| Account deactivated | Revoke every family + bump `token_version` |
| Refresh reuse detected | Revoke the affected family only |
| Role changed | Bump `token_version` (access tokens die; refresh keeps working) |
| Admin "revoke sessions" on a user | Revoke every family of that user |

Revoked rows are retained (not deleted) for reuse detection and audit, and pruned by a
scheduled job after 30 days past `expires_at`.

---

## 8. CSRF

- Strategy: **double-submit cookie** using Spring Security's
  `CookieCsrfTokenRepository.withHttpOnlyFalse()` with cookie `XSRF-TOKEN` and header
  `X-XSRF-TOKEN`, plus the `CsrfTokenRequestAttributeHandler` (no BREACH masking in
  the header path).
- Protected: every `POST`, `PUT`, `PATCH`, `DELETE` under `/api/v1/admin/**` and
  `/api/v1/auth/logout` **when authentication came from cookies**.
- Exempt: `POST /api/v1/auth/login`, `/auth/refresh`, `/auth/forgot-password`,
  `/auth/reset-password` (no session to protect; protected by SameSite, rotation and
  rate limits), all `GET`/`HEAD`/`OPTIONS`, and requests that carry **no session cookie
  at all** — this is what makes future API-client bearer requests CSRF-safe, since a
  bearer header is not ambient and a browser never attaches it to a cross-site request.
- Additional defence: for cookie-authenticated non-GET requests, verify `Origin`
  (falling back to `Referer`) is in the allowed-origins list; mismatch → 403
  `CSRF_ORIGIN_MISMATCH`. This is implemented as a small filter, independent of the
  token check, so a stolen CSRF cookie alone is not enough. The exemption is decided by
  cookie authority alone: **the presence of an `Authorization: Bearer` header never
  skips the check** for a request that also carries `forma_at`/`forma_rt`.
- The SPA bootstraps the token from `GET /api/v1/auth/csrf`. A missing/invalid token →
  `403 CSRF_TOKEN_INVALID` with the standard error envelope.
- CSRF failures are logged at INFO with the path and origin, never with the token.

---

## 9. CORS

- Allowed origins: `cms.cors.allowed-origins` (comma list, env
  `CMS_CORS_ALLOWED_ORIGINS`). Dev default `http://localhost:3000`; prod has **no
  default** and startup fails if empty.
- `allowCredentials = true`; therefore wildcard origins are rejected at startup.
-   Allowed methods: `GET, POST, PUT, PATCH, DELETE, OPTIONS`.
  Allowed headers: `Authorization, Content-Type, X-Request-ID, X-XSRF-TOKEN, If-Match,
  If-None-Match`. Exposed headers: `X-Request-ID`, `ETag`.
- `maxAge = 3600`. Preflight requests are permitted without authentication.
- CORS is configuration only; it is never used as an authorization mechanism.

---

## 10. RBAC and permission checks — concrete rules

- Permissions are checked with authorities named `module:action`, e.g. `media:create`.
- Read endpoints: `module:read`. Write endpoints: the specific action; `manage`
  satisfies any action of that module.
- Public endpoints never consult role permissions; they are gated by publication state
  and API-client scopes only.
- The frontend's `snapshot.role` ("preview as Administrator/Editor/Author") is a
  **UI preview device only**. The backend never accepts a role id from the client as
  proof of identity or authorization. Any request carrying `X-Preview-Role` or similar
  is ignored.
- Permission matrix is exposed read-only at `GET /api/v1/auth/permissions` so the
  dashboard can render the same matrix it renders today (path aligned with
  API_DESIGN.md §3 in Phase 2).

---

## 11. Public API security model

### 11.1 Exposure rules

- `/api/v1/public/**` reads **only** `entries.published_data` for rows with
  `status = PUBLISHED` and a non-null snapshot. Draft, in-review, scheduled and archived
  content is invisible; archived previously-published content is also hidden. The
  delivery SQL never selects `entries.data`.
- Never exposed: `author_id`, internal status, `created_at`/`updated_at` of drafts,
  revision history, unpublished translations, internal notes, media storage paths,
  permission or user data.
- Response field set = fields declared `public_read = true` on the content type
  (default true; admins can hide fields). `?fields=` may **narrow** that set; it can
  never widen it. Unknown or non-public field names → `400 VALIDATION_FAILED` with a
  `fields[]` entry.
- Relations are expanded only when requested (`?populate=author`), max 5 public relation
  fields per request, each capped at 25 items, with a bounded recursion depth (5).
- Pagination: `page` ≥ 1, `size` 1..100 (default 25). `sort` is limited to `publishedAt`,
  `title`, `slug` (plus a deterministic id tiebreaker).
- Filters: only public fields, only `eq/ne/in/gt/gte/lt/lte/contains/exists`; at most
  10 clauses and 50 `in` values. Invalid fields/operators/operands → 400; values are
  bound parameters and JSONB numeric comparisons are type-guarded.
- Public collection and document responses are `Cache-Control: public, max-age=60` with
  an `ETag` derived from the page's published revisions / the document's publication
  revision; matching `If-None-Match` answers `304`. Admin responses remain
  `Cache-Control: no-store`.
- 404 (not 403) for unpublished or non-existent slugs, so the API does not reveal the
  existence of drafts. An explicit disabled/unknown `locale` is also 404; a missing
  document in an enabled locale follows a cycle-safe fallback chain (max 8 hops) and
  reports the actual locale in `Content-Language` and the document body. Collections do
  not substitute a different locale for an empty result.

### 11.2 Public endpoints (exhaustive)

| Method | Path |
| --- | --- |
| GET | `/api/v1/public/content-types` |
| GET | `/api/v1/public/content-types/{apiId}` |
| GET | `/api/v1/public/{apiId}` |
| GET | `/api/v1/public/{apiId}/{slug}` |
| GET | `/api/v1/public/locales` |
| GET | `/api/v1/public/menus/{uid}` |
| GET | `/api/v1/public/settings` |

`{apiId}` must match a content type whose `kind = COLLECTION` (or `SINGLE`, which
returns the single published document) and `public_api_enabled = true`. Anything else
is 404. There are no other anonymous business endpoints.

### 11.3 API client authentication (optional on public reads)

- Optional: anonymous public reads are allowed and rate-limited per IP. A valid API
  client token raises the limit and is checked against the route's scope. Scopes gate
  public delivery routes only; `content:preview` is catalogued but currently unlocks no
  route (it is reserved for a future admin-authenticated preview endpoint).
- Token: `fca_<publicId(12)>_<secret(43)>`. Only `sha256(secret)` and the display prefix
  `fca_<publicId>_…` are stored. Lookup by `publicId`, then constant-time comparison of
  the hash.
- Checks: status `ACTIVE`, `expires_at` null or future, scope present for the route,
  client not revoked. Failures are 401 with the standard envelope and are logged.
- `last_used_at` updates at most once per 60 s per client to avoid a write per request.
- API client tokens are unrelated to user JWTs: they never authenticate admin routes.
- Implemented in `security.filter.PublicApiFilter`, registered before `CsrfFilter` and
  only on `/api/v1/public/**`. It never reads a cookie, so cookie CSRF/Origin behaviour is
  unchanged; a cookie session continues to require the CSRF token. A bearer request is
  authenticated by the client only.
- Route scopes: menus → `menus:read`, settings → `settings:read`, everything else →
  `content:read`. `content:preview` is in the catalog but no public route consumes it.
- Fail closed: a malformed scheme, an invalid/expired/inactive/revoked token answers `401`
  and the request stops; it never falls through as anonymous. A missing scope is `403`.
- Rate limiting counts a request once — authenticated clients in the client bucket,
  anonymous calls in the per-IP bucket. Disabling `cms.rate-limit.enabled` turns off
  only the counters; token validation and scope enforcement remain active.

---

## 12. Webhook security

- URL must be `https`. `http` is rejected at creation time and at delivery time.
- SSRF guard before every delivery:
  1. Resolve hostname; reject if any resolved address is loopback, private (RFC1918),
     link-local, multicast, unspecified, or IPv6 unique-local/loopback.
  2. Pin the connection to one of the validated resolved addresses, while retaining SNI
     and hostname verification. This closes the DNS-rebinding window without a second
     resolver call.
  3. No redirects; a 3xx is a delivery failure.
  4. Connect timeout 3 s, request timeout 5 s, response body capped at 16 KB and
     discarded.
  5. Optional `cms.webhooks.allowed-hosts` allowlist for high-security deployments.
- Signing: `X-Forma-Signature: t=<unix-seconds>,v1=<hex hmac-sha256(t + "." + rawBody)>`.
  Secret: 32 random bytes, shown once at creation/rotation, stored **encrypted**
  (AES-256-GCM with `CMS_WEBHOOK_ENC_KEY`) because HMAC requires the plaintext at
  delivery time. Only the prefix `whsec_xxxxxxxx` is exposed by the API.
- Payloads contain public identifiers and event names only — no secrets, no user data
  beyond ids already public, no draft content.
- Delivery is durable, not an in-memory `@Async` queue: a transactional listener writes
  one `webhook_deliveries` row per matching endpoint **inside the business transaction**
  (rollback leaves no work), and a bounded worker claims due rows with
  `UPDATE … SKIP LOCKED` plus a lease, so two instances cannot send the same attempt. HTTP
  I/O runs outside any transaction and the outcome is written in a separate short
  transaction.
- Failures retry after 1 m, 5 m, 15 m and 1 h; attempt 5 is terminal (`next_retry_at`
  becomes `NULL`). History is capped at the newest 100 rows per endpoint and pruned after
  30 days. Redelivery creates a new linked row (`parent_delivery_id`) and never rewrites
  history. Successful deliveries are never retried.
- The TLS connection is pinned to the validated IP while hostname verification/SNI still
  apply, so a DNS answer that changes between validation and connect cannot redirect the
  request. `cms.webhooks.trust-all-tls` and `allow-private-targets` exist for the test
  suite only and fail startup under the `prod` profile.
- `2xx` = success; every other status, timeout and connection error is a failure.
  Response bodies are never stored.

---

## 13. File upload security

- Multipart limits: `spring.servlet.multipart.max-file-size=25MB`,
  `max-request-size=26MB` (configurable), plus the effective upload limit from the
  `settings.max_upload_mb` workspace setting, falling back to
  `cms.media.max-upload-mb` (default 25MB). The service checks the declared size before
  staging and counts bytes while streaming, so a higher container limit does not bypass
  the setting. Oversize → `413 PAYLOAD_TOO_LARGE`; no row or final file is left behind.
- Accepted types (allowlist; extension, magic bytes and a supplied MIME type must agree):
  `jpg/jpeg`, `png`, `webp`, `gif`, `pdf`, `docx`, `xlsx`, `pptx`, `txt`, `csv`, `mp4`,
  `webm`, `m4a`, `mp3`, `wav`. SVG, HTML, XML, generic ZIP/archives, macro-enabled Office
  files and executables are rejected. The exact matrix is in [MEDIA.md](MEDIA.md).
- Magic-byte verification is implemented in `media.FileTypeDetector` (no external
  dependency): the detected type must equal the declared MIME type family and the
  extension's type. Mismatch or an ambiguous/truncated file →
  `415 UNSUPPORTED_MEDIA_TYPE`. Empty → `400 VALIDATION_FAILED`.
- Filenames: the client filename is stored as metadata only, sanitized and truncated to
  255 chars; it is never used for storage. The stored name is
  `UUID.randomUUID() + "." + canonicalExtension`.
- Path: `MEDIA_ROOT/{public|private}/yyyy/MM/<uuid>.<ext>`. The root is absolute-ized and
  normalized at startup. Every resolved path is checked against the real root; traversal,
  absolute paths, Windows drive paths and symlink escapes are rejected. Directories are
  created through the storage boundary; files are moved into a fresh UUID path (never
  overwritten).
- Files are written to a `.staging` temp file inside the root and atomically moved where
  supported. A database failure removes the new file; a replacement removes the old file
  only after commit; the remaining crash window is documented in MEDIA.md.
- Permissions: files readable by the service user and the web-server group only. Uploaded
  files are never executed and the upload directory is not on the static classpath.
- **Visibility defaults to `PRIVATE` for every upload.** Private files are stored under
  `<media-root>/private/yyyy/MM/`, are **not** mapped in Nginx, and are streamed only by
  `GET /api/v1/admin/media/{id}/content` after a `media:read` check. That endpoint sends
  `X-Content-Type-Options: nosniff`, a safe `Content-Disposition`, and supports single
  `Range` requests (`206`/`416`, `Accept-Ranges: bytes`).
- An asset is served publicly only when the caller explicitly sets `visibility = PUBLIC`;
  changing visibility moves the file before the public URL is returned. Public files live
  under `<media-root>/public/yyyy/MM/` and are served by Nginx with `nosniff`,
  `Content-Disposition: inline` only for the raster/PDF/video/audio set, directory listing
  off, dotfiles denied, and no private alias. `url` is returned only for public assets.
- Deletion: allowed only when no published entry references the asset (including
  `published_data`). Referencing drafts produce `409 MEDIA_IN_USE` with the referencing
  entry ids unless `?force=true` and the caller has `media:manage`. Forced cleanup removes
  only draft JSON pointers and their derived rows in the same transaction, preserves
  immutable revisions, and is emitted to the security/audit logger (persistent activity
  logging is Phase 8). A concurrent entry reference and media deletion take PostgreSQL
  transaction advisory locks in the same UUID order, so a dangling reference cannot be
  committed.
- Entry writes lock the referenced `media_assets` rows and reject missing/soft-deleted
  assets and assets whose actual `MediaKind` is outside the field's `mediaTypes`
  (`422 ENTRY_VALIDATION_FAILED`, `MEDIA_ASSET_NOT_FOUND` / `MEDIA_TYPE_NOT_ALLOWED`).
  Client-supplied MIME/kind strings are not an authorization decision.

### 13.1 Rich text content and the delivery boundary

- Rich-text field values are **stored verbatim** and returned verbatim by the admin API.
  Administrators are trusted authors, and rewriting stored content would silently change
  what an editor approved.
- The `delivery` module **sanitizes every HTML value before it leaves
  `/api/v1/public/**`**, using jsoup 1.18.3 and a conservative relaxed allowlist. Scripts,
  event-handler attributes, `javascript:`/`data:` URLs, `iframe`/`object`/`embed`,
  `form`/`input` and expression-bearing inline styles are removed; safe headings,
  paragraphs, lists, links, emphasis and tables are retained. The pass is recursive for
  component and dynamic-zone values. Sanitization happens at read time, so it also covers
  content published before a sanitizer rule was added, and it never writes back to
  `data`, `published_data` or a revision.
- The API always answers JSON; it never serves CMS content as `text/html`. Rendering
  applications keep their own CSP, and the API does not guarantee the safety of
  third-party embeds inside otherwise-allowed markup.
- `PublicDeliveryIT` asserts script tags, event handlers, `javascript:` links and unsafe
  embeds/styles are neutralized on the public response while the stored JSONB is
  byte-for-byte unchanged.

---

## 14. Rate limiting

Phase 2 (in-memory, single instance), moved to Redis later with the same limits:

| Bucket | Limit |
| --- | --- |
| `POST /auth/login` per IP | 10 / 5 min |
| `POST /auth/login` per email | 5 failures / 15 min → 15 min lockout |
| `POST /auth/refresh` per IP | 60 / 5 min |
| `POST /auth/forgot-password` per IP | 5 / 15 min |
| `POST /auth/forgot-password` per email | 3 / 60 min |
| Public API per IP | 120 / 1 min (`CMS_RATE_LIMIT_PUBLIC_PER_IP`) |
| Public API per API client | 600 / 1 min (`CMS_RATE_LIMIT_PUBLIC_PER_CLIENT`) |
| Media upload per user | 30 / 1 min (`CMS_RATE_LIMIT_MEDIA_PER_USER`) |

All three Phase 8 buckets are implemented in the bounded in-memory `RateLimiter`
(`cms.rate-limit.*`): a fixed-window counter in a map capped at `max-entries` (default
10 000) with scheduled eviction. It never blocks on external I/O and never stores raw IPs
(salted SHA-256 keys only).

**Single-instance limitation:** limits are per application instance until the Redis plan is
executed. With N instances the effective limit is up to N × the configured value. This is
documented in `docs/REDIS_PLAN.md` and must be reflected in any multi-instance deployment.

A public request is counted in exactly one bucket — the API-client bucket when a valid
token authenticated the call, otherwise the per-IP bucket — so a client token never
double-counts against the IP limit. Media uploads are counted per authenticated user only
after the request is authorized. Responses: `429 RATE_LIMITED` with `Retry-After`; admin
routes are not subject to these buckets.

Implementation split (Phase 2): per-IP buckets run in `AuthRateLimitFilter` before the
CSRF filter; per-email buckets (login lockout, forgot-password) run inside the services
because they need the request body. A locked account answers
`429 ACCOUNT_TEMPORARILY_LOCKED`.

---

## 15. Security logging

- Dedicated logger `SECURITY` at INFO, always with: event name, outcome, actor id (or
  hashed email), hashed IP, user agent family, request id. Never tokens or passwords.
- Events: login success/failure, lockout, refresh success, refresh reuse detected,
  logout, password change/reset, role change, permission change, account
  activate/deactivate, API client created/revoked, webhook secret rotated, CSRF
  failure, authorization denial (403) on admin routes, upload rejection, SSRF block.
- Business audit trail (`activity_logs`) is separate and append-only; it records actor,
  action, entity type/id, timestamp, and a small metadata JSONB that must pass a
  denylist (`password`, `token`, `secret`, `authorization`, `cookie` keys are stripped).
- Request logging (if enabled) redacts `Authorization`, `Cookie`, `Set-Cookie` and the
  bodies of `/auth/**`.

---

## 16. Secrets and configuration

| Secret | Env var | Notes |
| --- | --- | --- |
| JWT signing key | `CMS_JWT_SECRET` | ≥ 32 bytes, no default, validated at startup |
| Webhook encryption key | `CMS_WEBHOOK_ENC_KEY` | 32 bytes base64 |
| Database password | `CMS_DB_PASSWORD` | no default |
| Bootstrap admin password | `CMS_BOOTSTRAP_ADMIN_PASSWORD` | only used by the dev/bootstrap migration path |

- `.env.example` documents variable names with placeholder values only.
- No secret is committed; `application.yml` contains placeholders and non-secret
  defaults.
- Production requires the `prod` profile; `Secure` cookies and strict CORS are
  enforced by that profile. Running `prod` without the profile-specific secrets fails
  at startup.

---

## 17. Security test requirements (must exist before a phase is approved)

| Area | Test |
| --- | --- |
| Passwords | hash ≠ plaintext, verification, strength 12, length limits |
| Login | success sets both cookies with correct attributes; wrong password and unknown user produce identical 401; inactive user rejected; lockout after 5 failures |
| JWT | valid token accepted; expired rejected; wrong `iss`/`aud` rejected; tampered signature rejected; stale `tv` rejected |
| Refresh | rotation returns a new token and revokes the old; replay outside grace revokes the family; replay inside grace does not; expired token rejected; concurrent refresh (two threads) yields exactly one success |
| Logout | cookies cleared; family revoked; refresh with the old token fails |
| CSRF | POST without header → 403; with header → success; API client bearer request without CSRF → success; foreign Origin → 403 |
| CORS | allowed origin gets headers; disallowed origin does not; wildcard+credentials rejected at startup |
| RBAC | author cannot create content type; editor cannot manage users; permission change takes effect immediately; no role-name branch exists |
| Public API | draft/scheduled/archived invisible; unpublished slug → 404; field allowlist cannot widen; complexity limits enforced |
| Media | traversal filename rejected; MIME mismatch rejected; oversize rejected; private asset not served anonymously; delete guard |
| Webhooks | signature verifies with the stored secret; loopback/private URL blocked; redirect not followed; retry recorded |
| Revocation | password change kills access tokens and refresh families |
| Password reset | reset revokes every refresh family issued before it (old refresh token → 401); all rows carry `revoked_reason = PASSWORD_CHANGED` |
| Reset token race | two concurrent submissions of one token → exactly one reset succeeds, the other returns `INVALID_RESET_TOKEN` |
| CSRF + bearer | a cookie-authenticated write is origin-checked even when it also sends `Authorization: Bearer`; a bearer-only request is not origin-blocked |

---

## 18. Phase 2 implementation notes

Decisions taken while implementing this specification; nothing here weakens a control.

1. **Permission matrix path.** Implemented at `GET /api/v1/auth/permissions`, matching
   API_DESIGN.md §3. §10 above was amended to the same path.
2. **Activity records.** `activity_logs` is a Phase 8 table. Until then the dedicated
   `SECURITY` logger records login, lockout, refresh, reuse, logout, password and CSRF
   events with ids and hashes only. The activity-log writes described in §3.1/§7.2 are
   added with that module; no record is silently dropped from the plan.
3. **Rate limiting split.** Per-IP buckets live in `AuthRateLimitFilter`; per-email
   buckets live in the services because they need the request body. Both use salted
   SHA-256 keys and a bounded in-memory map.
4. **Refresh rotation transaction.** Rotation holds `SELECT … FOR UPDATE` on the token
   row. Revocation on reuse therefore happens in the same transaction, which is
   configured `noRollbackFor = ApiException` so the revocation commits before the 401
   is thrown. A nested transaction would deadlock against the row lock.
5. **Stale tokens.** The JWT filter records the reason on the request, so the entry
   point answers `401 TOKEN_STALE` (rather than a generic 401) and the SPA knows to
   refresh instead of re-prompting.
6. **Bearer and CSRF.** The origin filter keys off cookie authority only, never off the
   presence of an `Authorization: Bearer` header. A bearer-only request carries no ambient
   authority and is therefore exempt; a request with session cookies is origin-checked
   even if it also presents a bearer header. API-client authentication itself is Phase 8,
   at which point this rule already holds without changes.
7. **Development secret.** `application-dev.yml` contains an explicitly insecure JWT
   secret marked development-only; `prod` has no default and fails to start without
   `CMS_JWT_SECRET` (≥ 32 bytes).
8. **Foreign Origin.** The origin filter runs before the CORS filter so a disallowed
   Origin receives `403 CSRF_ORIGIN_MISMATCH` in the standard envelope.
9. **Password reset ends sessions.** A reset revokes every refresh-token family of the
   user (§7) with `revoked_reason = PASSWORD_CHANGED` — the same reason as an
   authenticated password change, because the cause is identical: the credential changed.
   The bump of `token_version` invalidates outstanding access tokens.
10. **Single-use reset tokens are lock-serialized.** `resetPassword` reads the token with
   `SELECT … FOR UPDATE`, so a second concurrent submission waits for the first to commit
   and then sees `used_at` set. No conditional-update retry loop is needed, and the
   password write and session revocation commit atomically with the consumption.

---

## 18. Phase 3 implementation notes

1. **No new migration was required.** `V1` already defines roles, permissions, grants,
   users and the `ON DELETE RESTRICT` role foreign key; `V2` already provides the hashed
   single-use token table. Account activation therefore reuses `password_reset_tokens`
   (hashed, 30-minute TTL, single use) instead of adding an activation column, and role
   deletion cannot orphan users even if a check is bypassed. `V3__identity_refinements.sql`
   was deliberately not created.
2. **Every admin handler is gated.** Users, roles, permissions and the existing health
   controller carry an explicit `@PreAuthorize`; `AdminEndpointAuthorizationIT` reflects
   over the live context and fails when an `/api/v1/admin` handler has a missing or blank
   annotation, including controllers added by future phases.
3. **Anti-escalation guard.** `GrantGuard` requires the requested effective grants to be
   a subset of the caller's effective permissions; only `roles:manage` bypasses it. It is
   applied to role creation/update and to user creation/role assignment, so a delegated
   user manager cannot hand out permissions it does not hold and cannot create or assign
   a role containing `roles:manage`.
4. **Self-modification.** Changing your own role or active flag and deleting yourself are
   rejected with `403 SELF_MODIFICATION_FORBIDDEN` (API_DESIGN lists the code under 403;
   this supersedes the 409 noted in earlier revisions of §5.2). Editing your own name or
   email is allowed — it cannot change authority.
5. **Session effects.** Role assignment bumps `token_version` (stale access token →
   `401 TOKEN_STALE`, refresh picks up the new role). Deactivation, soft delete and
   `revoke-sessions` bump `token_version` and revoke every refresh family. Editing a
   role's grants touches no token; authorities are re-read per request.
6. **Role safety rails.** System roles cannot be deleted (`409 CONFLICT`), an assigned
   role cannot be deleted (`409 ROLE_IN_USE`), the `super-admin` role must retain
   `roles:manage` (`409 CONFLICT`), and role codes are validated slugs that are immutable
   after creation. A permission key the catalog does not define is a `400`, never a
   silently ignored grant.
7. **Activation/reset token exposure.** Tokens are returned in admin responses only when
   `cms.security.reset.expose-token=true` (dev and test). Production keeps it false: v1
   has no email delivery, so production administrators create accounts with a password
   or trigger a reset whose token is delivered out of band in a later email phase. Tokens
   are never logged in production (`log-tokens=false`).
8. **Soft delete.** `DELETE /api/v1/admin/users/{id}` sets `active=false`, bumps the
   credential epoch and revokes sessions; the row is retained for audit and referential
   integrity. Deactivating an already inactive user is idempotent.

---

## 19. Phase 4 implementation notes

1. **No new permission names.** Content modelling reuses the seeded
   `content-types:{read,create,update,delete}` and
   `components:{read,create,update,delete}` grants; every new handler carries an explicit
   `@PreAuthorize`, and the reflection gate now covers `ContentTypeController` and
   `ComponentController` as well as health, users, roles and permissions.
2. **Aggregate boundary.** Components are schemas with `kind = COMPONENT`; the component
   endpoints answer `404` for entry types and the content-type endpoints answer `404` for
   components. A caller cannot reach component mutation through the content-type
   permission (or the reverse).
3. **Graph validation before persistence.** Component references are rebuilt from the
   stored schema graph plus the pending write, then checked for cycles (self, direct and
   indirect) and depth. A rejected write persists nothing; the error is
   `422 COMPONENT_CYCLE` / `422 COMPONENT_DEPTH_EXCEEDED`.
4. **Schema immutability.** Field keys are immutable (`409 FIELD_KEY_IMMUTABLE`). Once
   entries exist the entry-usage port reports it: field types cannot change, fields
   cannot be removed and the schema cannot be deleted (`409 FIELD_TYPE_IMMUTABLE`,
   `FIELD_REMOVAL_FORBIDDEN`, `CONFLICT`). Adding fields stays allowed. Phase 5 replaces
   the Phase 4 no-entries adapter with a real query; the guard and its tests do not change.
5. **Version integrity.** A schema mutation takes the schema-graph advisory transaction
   lock, then the content-type row lock, bumps `version` when structural and inserts the
   snapshot in the same transaction. A failed snapshot insert rolls the live change back,
   so the schema and its history cannot diverge.
6. **Deletion guards.** A component referenced by any field cannot be deleted; a content
   type that is a relation target cannot be deleted; entries (Phase 5) block content-type
   deletion. Guards run inside the write transaction, not only in the UI.
7. **Graph serialization.** Every write that can change component-reference edges takes
   one PostgreSQL advisory transaction lock before the row lock; the whole resulting graph
   is then checked for cycles and for a maximum depth of 5, including ancestors whose
   depth the new edge increases. Reference creation and target/component deletion share
   the same lock, so they cannot interleave into a dangling reference. Lock order is
   identical for all writers (advisory, then row), so there is no deadlock cycle.
8. **Legacy metadata is opaque.** `legacy` string maps are stored and returned verbatim
   (bounded to 50 entries per schema/field, keys ≤ 64 and values ≤ 2000 characters) and
   are never evaluated, used for authorization, or concatenated into SQL.

---

## 20. Phase 8 implementation notes

1. **API-client filter ordering.** `PublicApiFilter` is registered before `CsrfFilter` and
   only on `/api/v1/public/**`. It never reads a session cookie, never writes the security
   context for admin paths, and answers `401`/`403` itself with the standard envelope, so a
   bad bearer token cannot degrade to anonymous. Scope mapping is path-based:
   menus → `menus:read`, settings → `settings:read`, otherwise `content:read`.
2. **Fail-closed token checks.** `ApiClientTokens` validates the exact format, length-bounds
   the input, looks up by public id and compares SHA-256 hex strings with
   `MessageDigest.isEqual`. Status, expiry and revocation are checked before the scope.
   `last_used_at` is written at most once per 60 s per client.
3. **Webhook delivery durability.** The outbox write happens in the business transaction;
   the worker claims with `SKIP LOCKED` plus a lease (`claimed_until`) and increments
   `attempt` at claim time. HTTP happens outside the transaction and the result is written
   in a separate short transaction. A restart cannot lose a pending row.
4. **Webhook TLS pinning.** `SsrfGuard` returns the validated addresses; `WebhookSender`
   connects to a pinned address while hostname verification/SNI still apply, so DNS
   rebinding between validation and connect cannot redirect the request. Redirects are
   disabled. Test-only flags (`trust-all-tls`, `allow-private-targets`) fail startup in
   `prod`.
5. **Activity durability.** `ActivityRecorder` is a synchronous transactional listener:
   the audit row commits or rolls back with the business change. Metadata is recursively
   redacted and bounded before persistence; only a salted IP hash and request id are kept.
6. **Rate-limit accounting.** A public request is counted once — in the client bucket when
   a valid token authenticated it, otherwise in the IP bucket. Admin routes are never
   subject to these buckets. Memory is bounded by `cms.rate-limit.max-entries` with
   scheduled eviction. Limits are per instance until Redis is introduced.
7. **OpenAPI export.** `docs/openapi.json` is generated by `OpenApiIT` from the running
   application document and asserted to contain every controller path; it is not
   hand-maintained.
