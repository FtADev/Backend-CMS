# Forma CMS backend — Phase 10 final audit

Date: 2026-12-08

Scope: `FtADev/Backend-CMS`, branch `main`, starting commit
`102cff409d28e360a9a5defcc67a20d46e81a1c5`. The frontend repository
(`aaamirrr93/Dashboard-CMS`) was not opened, modified, built, committed or pushed in this
phase. The Phase 9 frontend integration remains **DEFERRED — NOT TESTED** against a live
backend.

## 1. Architecture summary

One Spring Boot 3.5 / Java 21 application with cookie-JWT authentication, method-level
permissions and two HTTP surfaces:

- `/api/v1/admin/**` — authenticated, explicit `@PreAuthorize` on every controller
  operation; JWT claims contain only identity/session metadata and permissions are
  reloaded per request.
- `/api/v1/public/**` — anonymous, read-only projections of `published_data`; optional
  `fca_…` API clients add a route scope and a separate rate-limit bucket. They cannot
  authenticate an admin route.
- PostgreSQL 16 is authoritative; Flyway owns schema creation, Hibernate only validates.
- Media bytes live under `MEDIA_ROOT` in `public/`, `private/` and `.staging/`.
- Publishing uses row locks and version-checked updates; the scheduler processes one
  entry per transaction. Webhooks use a transactional outbox plus a `SKIP LOCKED` lease
  worker. Audit rows are written synchronously in the business transaction.

## 2. Tests executed and results

Command (Java 21, PostgreSQL/Testcontainers, no H2, no skipped tests):

```bash
JAVA_HOME=<jdk-21> ./mvnw -B clean verify
```

| Suite | Tests | Failures | Errors | Skipped | Result |
| --- | ---: | ---: | ---: | ---: | --- |
| Unit (Surefire) | 63 | 0 | 0 | 0 | Pass |
| Integration (Failsafe/Testcontainers) | 226 | 0 | 0 | 0 | Pass |
| **Total** | **289** | **0** | **0** | **0** | **BUILD SUCCESS** |

The integration suite starts one `postgres:16-alpine` container per JVM. Every
`*IT` class ran; none was disabled or converted to mocks. The final count includes the
new Phase 10 `PublicApiAuthenticationIT` regression test plus the `CorsPropertiesTest`
and `RichTextSanitizerTest` unit coverage.

## 3. Migration verification

The migration suite validates checksums and the applied sequence.

| Scenario | Test and result |
| --- | --- |
| Fresh empty database → V8 | `FlywayMigrationIT` applies `V1, V2, V4, V5, V6, V7, V8`, current version `8`, all `SUCCESS`; checksums validate; all tables, pgcrypto, 91 permissions, 4 roles, grants and the settings singleton exist. |
| Previous supported V7 → V8 | `ContentModelMigrationIT.upgradesV7ToV8...` preserves the settings values and version, adds menus/menu_items/api_clients/webhook_endpoints/webhook_deliveries/activity_logs, and creates the expected indexes. |
| V2 → V8 | Existing users, roles, permissions, grants and settings survive; the V3 gap is skipped cleanly. |
| V4 → V8 | Existing content types, fields and schema versions survive. |
| V5 → V6 → V8 | Entries, revisions, relations and media FK validation survive; the media FK is validated. |
| V6 → V7 → V8 | Published snapshots, publication revisions, locale guards and new indexes survive. |
| Application restart | A second migration call reports `migrationsExecuted = 0`; the application starts against the already-migrated schema. |
| Seed isolation | `FlywayMigrationIT.settingsSingletonIsSeededOnce` migrates a separate schema and asserts exactly one seeded settings row. |

No historical migration file was edited. V3 remains intentionally unused. Rollback is
not automated: a failed release is restored from a PostgreSQL backup plus the matching
`MEDIA_ROOT` backup.

## 4. Security audit

### Authentication and authorization

- HS256 signature, issuer, audience, expiry with 30 s skew and token-version checks are
  enforced in `JwtService`/`JwtAuthenticationFilter`; authorization data is reloaded per
  request.
- Refresh tokens are stored only as SHA-256 hashes, rotated under a row lock, and replay
  outside the grace window revokes the family. Concurrent refresh tests pass.
- Password change/reset bumps the credential epoch and revokes all refresh families.
  Disabled/deleted users fail authentication on the next request.
- Every admin controller operation has an explicit `@PreAuthorize`. The reflection test
  `AdminEndpointAuthorizationIT` covers the controller surface; RBAC and grant-escalation
  rules are covered by `RbacMatrixIT`, `RoleManagementIT`, `UserManagementIT` and
  `PermissionChangeEffectIT`.
- A bearer API client is considered only by `PublicApiFilter` on `/api/v1/public/**`; it
  is never read as a user JWT and cannot authorize an admin route (`ApiClientIT`).
- Self-protection blocks changing your own role, deactivating yourself and deleting
  yourself. Deactivation/role changes bump the token version and revoke refresh families.

### CSRF, CORS, cookies

- Cookie-authenticated unsafe requests require both the double-submit CSRF token and an
  allowed `Origin`/`Referer`; a bearer header does not exempt a request that also carries
  session cookies. `CsrfCorsIT` covers missing token, foreign origin, missing origin and
  bearer-plus-cookie cases.
- Login, refresh, forgot-password and reset-password are deliberately exempt from the CSRF
  token (no ambient session authority for login; refresh is a rotating cookie flow). This
  is the documented existing design and is recorded as a low-severity residual risk below.
- CORS uses exact configured origins with credentials; no wildcard is accepted.
- Production cookies are `HttpOnly`, `Secure`, `SameSite=Lax`; refresh is scoped to
  `/api/v1/auth`.

### Public content

- Public projection emits only published snapshots and `public_read` fields. Rich-text
  values pass through `RichTextSanitizer` (jsoup relaxed allowlist): scripts, event
  handlers, styles, frames, forms and non-HTTP(S) URL schemes are removed. The new
  `RichTextSanitizerTest` covers scripts, event handlers, frames, images and
  `javascript:` links.

### Media

- Private files are never mapped by the static resource handler or the Nginx public alias;
  the authenticated `/api/v1/admin/media/{id}/content` endpoint requires `media:read`.
- Uploads use magic-byte detection, extension/MIME agreement, size checks, generated
  storage names, path containment and symlink rejection. `FileTypeDetectorTest`,
  `LocalFileStorageTest` and `MediaIT` cover these paths.
- Deletion blocks published references and, without `force`, draft references. Forced
  cleanup requires `media:manage`.

### Webhooks

- HTTPS-only, credentials/fragments rejected, port 443 enforced for public targets,
  hostname resolution checked against private/loopback/link-local/multicast/reserved
  ranges, optional host allowlist, no redirects and bounded response reads.
- The sender connects to a validated pinned address while preserving SNI/hostname
  verification. `SsrfGuardTest` covers representative private and mapped addresses.
- Secrets are 32 random bytes encrypted with AES-256-GCM; only the prefix is returned on
  reads. The one-time value is returned only by create/rotate. `WebhookIT` verifies the
  secret is not in list/detail responses or the stored ciphertext.
- Delivery rows are created inside the business transaction, claimed with `SKIP LOCKED`
  plus a lease, retried with backoff and capped at five attempts. The worker revalidates
  the URL before every attempt.

### Findings

| Severity | Finding | Status |
| --- | --- | --- |
| Major (fixed) | `PublicApiFilter` skipped token validation and scope checks whenever `cms.rate-limit.enabled=false`, so an invalid or under-scoped bearer request could fall through as anonymous. | Fixed; rate limiting is now independent of authentication. New `PublicApiAuthenticationIT` regression test. |
| Low | Login is CSRF-exempt; an attacker could attempt login CSRF (logging a victim into an attacker-controlled account). SameSite cookies, generic credentials and rate limits reduce impact; no privileged action is possible without the victim's subsequent actions. | Documented, accepted for v1. |
| Low | `/v3/api-docs` and Swagger UI are publicly reachable by default; the Nginx reference leaves them commented out. | Deployment should block them at the proxy or disable springdoc in production. Documented. |
| Low | A wildcard CORS origin with credentials is unsafe. | Fixed: `CorsProperties` now rejects `*`, blank entries and therefore fails startup; `CorsPropertiesTest` covers it. |
| Low | Rate limits and login lockouts are in-memory per instance; N instances multiply the effective limits. | Documented; Redis remains optional/deferred. |
| Low | Webhook delivery is at-least-once; a crash after remote acceptance but before the result write can resend the same delivery id. | Documented; consumers should deduplicate by `X-Forma-Delivery`. |

No known critical or major security defect remains after the fix above.

## 5. Transaction and concurrency findings

- Entry writes and publishing take the entry row lock; version checks return
  `409 CONCURRENT_MODIFICATION` rather than overwriting. Media advisory locks are taken
  before entry locks in UUID order, so deletion and new references cannot cross.
- Publishing appends the immutable revision and updates the published snapshot in one
  transaction; a conflict rolls the revision back. Each scheduled entry has its own
  transaction; one failure does not abort the batch.
- Refresh rotation serializes on the token row and uses `noRollbackFor` only where a
  revocation must survive the rejection.
- Webhook claims increment the attempt and set a lease atomically; HTTP I/O is outside a
  database transaction. A crashed lease is reclaimed after expiry.
- Media create/replace/view changes register after-commit/after-rollback compensation.
  The unavoidable crash window between filesystem move and database commit is documented
  in `docs/README.md` and `docs/MEDIA.md`; cleanup and missing-file reporting cover it.
- **Fixed:** webhook test/redelivery previously selected the newest delivery after
  insert, which could return another concurrent row. `enqueue` now generates and returns
  the exact inserted UUID.

## 6. Performance findings

No speculative indexes or caching were added. Existing indexes cover the measured access
paths: entry list `(content_type_id, locale, status)` / `(content_type_id, updated_at)`,
published slug lookup, scheduled-due ordering, refresh-token hashes/families, webhook due
claims, activity timeline and media activity.

**Fixed N+1:** public menu assembly fetched published state once per referenced item
(up to 500 items). `MenuRepository.publishedEntryIds` now resolves all referenced entries
in one batched query, and `MenuIT.publicMenuHidesItemsWhoseEntryIsNotPublished` still
covers the visibility rule.

Findings without code changes:

- `WebhookService.list()` performs one endpoint query plus one delivery-history query per
  endpoint (bounded to 10 rows each). This is acceptable for the expected small number of
  endpoints; paginating the endpoint list is a future scalability improvement.
- `DeliveryRepository.types()` loads the complete active content-type/field catalog for
  each public request. The catalog is normally small, but a very large schema set would
  benefit from caching or targeted lookup.
- `MediaCleanupService.reportMissingFiles()` loads all active assets and performs one
  filesystem stat per asset on its scheduled run. It is intentionally conservative and
  not on a request path; a production with millions of assets should batch/stream it.
- Public and admin lists are bounded (100 rows max, default 25). Webhook/API-client/menu
  configuration lists are not paged; these are small administrative collections.
- Filesystem media is streamed in 64 KiB chunks with range support; response bodies are
  never loaded fully into memory. The upload staging file is capped at the configured
  limit.

## 7. Deployment and configuration findings

- `application.yml` has no default profile; `application-prod.yml` has no database,
  CORS, media-root or JWT-secret default. `JwtService` rejects a missing/short secret;
  `WebhookCrypto` rejects a missing/short/absent AES key and rejects test-only flags
  under `prod`; unresolved CORS/media variables fail startup.
- `.env.example` documents the development variables; a typo in the webhook allowlist
  name was corrected from `CMS_WEBHOOKS_ALLOWED_HOSTS` to `CMS_WEBHOOK_ALLOWED_HOSTS`.
- `docker-compose.dev.yml` defines PostgreSQL 16 and a loopback-only pgAdmin. It is a
  development dependency stack, not a production deployment manifest.
  `docker compose -f docker-compose.dev.yml config` was executed successfully.
- `deploy/nginx/forma.conf` is a reference with placeholders. It was **NOT TESTED** with
  `nginx -t`; Nginx is not installed in this environment. It must be validated on the
  target host after replacing `__DOMAIN__`, `__MEDIA_ROOT__` and the upstream.
- Production Compose is absent by design; no production container manifest was
  validated. Deployment uses the packaged JAR behind the documented reverse proxy.
- Required production secrets and media ownership/backups are documented in
  `docs/README.md`; no production secrets are committed.
- No production Docker Compose file is tracked; the project does not claim one was
  validated.

## 8. API and OpenAPI

- `OpenApiIT` exports the document from the running application and asserts every Phase
  8 controller path, the cookie security scheme, permission annotations, and the absence
  of test secrets. `docs/openapi.json` is regenerated by that test during `clean verify`.
- Public delivery paths, admin paths, HTTP methods, envelopes (`{data,meta}` /
  `{error:{code,message,traceId,fields,details}}`), pagination bounds and error codes were
  checked against the controllers and the API design.
- The one-time API-client `token` is present only in create/rotate responses; webhook
  `secret` only in create/rotate. List/detail responses omit both.
- No endpoint was added or changed in Phase 10; the OpenAPI document remains in sync.

## 9. Defects discovered and fixed

1. **Public API authentication was coupled to rate limiting.** Fixed in
   `PublicApiFilter`: the filter now always runs on `/api/v1/public/**`; invalid tokens
   and missing scopes are rejected even when `cms.rate-limit.enabled=false`.
   Regression test: `PublicApiAuthenticationIT`.
2. **Webhook test/redelivery response could identify the wrong delivery.** Fixed by
   returning the generated UUID from `WebhookRepository.enqueue` and using it directly in
   `WebhookService.test` and `redeliver`. Existing `WebhookIT` still covers test/redelivery
   lineage.
3. **Documentation/config drift.** Corrected the webhook allowlist variable name,
   entry-size variable name, V8 migration status, public endpoint table, CORS header
   list, webhook index description and media/operations deployment guidance.
4. **Wildcard CORS was accepted until request time.** `CorsProperties` now rejects `*`
   and blank origins at startup, because credentials are always enabled. Added
   `CorsPropertiesTest`.
5. **Public menu assembly had an N+1 query.** Replaced the per-item published probe with
   one batched query; existing `MenuIT` visibility coverage passes.

No backend API contract change was required.

## 10. Known limitations and deferred improvements

- Frontend integration and browser walkthrough: **DEFERRED — NOT TESTED**. The Phase 9
  frontend commit remains a separate repository concern; this phase did not touch it.
- Nginx `nginx -t` and Docker Compose production validation: **NOT TESTED** (Nginx is
  unavailable and no production manifest is tracked); the development Compose file passes
  `docker compose config`.
- An automated dependency-CVE database scan was **NOT TESTED**; `mvn dependency:tree`
  was reviewed, and versions are managed by Spring Boot 3.5.16 except springdoc 2.8.17 and
  jsoup 1.18.3.
- Email delivery for password reset/activation is not implemented; development token
  exposure is intentional and disabled in production.
- Redis-backed distributed rate limiting/lockout remains deferred; current limits are
  per instance.
- Media public visibility is controlled by `media:create`/`media:update`, not a separate
  publish permission.
- Webhook delivery is at-least-once; consumers must deduplicate on the delivery id.
- The media filesystem/database crash window cannot be eliminated without a distributed
  transaction; cleanup and reporting are the compensating controls.
- Swagger/OpenAPI should be blocked at the proxy or disabled in production if API shape
  disclosure is not desired.

## 11. Final readiness assessment

The backend passes the full Java 21 `clean verify` suite against PostgreSQL/Testcontainers
with zero failures, errors or skips; fresh, incremental and restart migrations pass; the
authorization, CSRF/CORS, media, webhook and public-delivery audits found no remaining
critical or major defect after the fixes above. Deployment prerequisites and residual
limitations are documented.

This is a backend readiness assessment, not a claim that the separate frontend integration
or a production infrastructure deployment was exercised. Those remain deferred and must
be verified before a full end-to-end production sign-off.
