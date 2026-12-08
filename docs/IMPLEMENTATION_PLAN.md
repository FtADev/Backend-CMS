# Forma CMS — Implementation Plan

> Status: **Phase 0 deliverable — for review.** No phase starts before the previous one
> is approved.

---

## 1. Ground rules

1. One phase at a time. At the end of each phase: implement → run the phase's tests →
   fix → self-review for architectural violations → update docs → report created and
   modified files, test output, unresolved issues → **stop**.
2. A phase is not "done" if any test in its gate fails or is skipped. Tests are never
   weakened to pass.
3. Documentation is updated in the same phase as the code it describes. A behaviour
   change without a doc change is a defect.
4. Migrations are append-only. An applied migration is never edited.
5. Every endpoint lands with its permission annotation, its OpenAPI entry, and at
   least one MockMvc test proving 401/403 for the wrong caller.
6. No phase adds a dependency that is not already listed in the brief's stack, except
   `springdoc-openapi-starter-webmvc-ui`, `testcontainers-postgresql`,
   `spring-security-test`, `flyway-core`/`flyway-database-postgresql` and (phase 8)
   `spring-boot-starter-validation`/`spring-boot-starter-actuator` — all of which are
   part of the agreed stack.

---

## 2. Foundation decisions to confirm before Phase 1

| # | Decision | Recommendation |
| --- | --- | --- |
| D1 | **Spring Boot version.** The existing `pom.xml` inherits `spring-boot-starter-parent:4.2.0`; the brief requires Spring Boot 3.x. | **Approved: `3.5.16`** (Java 21, Spring Framework 6.2, Spring Security 6.5, Hibernate 6.6). Phase 1 rewrote the parent and group/artifact ids to `com.cms:cms-backend`. |
| D2 | **Role cardinality** | One role per user (`users.role_id`), mirroring the frontend. Multi-role can be added later with a join table without breaking the API. |
| D3 | **Public API access** | Anonymous read for `PUBLIC` content, optional API-client bearer token for higher limits/scopes. No CMS login needed, as required. |
| D4 | **Media visibility default** | **Approved with modification: `PRIVATE` is the default for every upload.** An asset becomes public only when the uploader explicitly sets `visibility = PUBLIC`; private bytes are served only by the authenticated controller. |
| D5 | **Rich text handling** | **Approved with safeguard: stored and returned verbatim** (administrators are trusted authors), and **sanitized at the delivery boundary** — the `delivery` module sanitizes every HTML value it serves on `/api/v1/public/**` with an allowlist (jsoup, added in Phase 7). Stored content is never rewritten. |
| D6 | **Email** | No SMTP in v1: invitations and password resets create hashed tokens; delivery is out of scope, tokens are surfaced only in dev. |
| D7 | **Dev environment** | `docker-compose.dev.yml` with PostgreSQL 16 (and Redis from Phase 8 onward); media root is host-side (`MEDIA_ROOT`, F: drive). The backend runs from the IDE or Maven against `localhost:5433` — the Compose port, chosen because this host already runs a native PostgreSQL on 5432. |
| D8 | **Frontend repository v2** | Phase 9 proposes the resource-specific contract; until approved, a diff-based HTTP adapter keeps the current interface working. |
| D9 | **Scheduler** | Spring `@Scheduled` every 30 s + conditional `UPDATE … WHERE status='SCHEDULED' AND scheduled_at <= now()`. Single instance is fine; Redis lock arrives with the Redis phase. |
| D10 | **Nginx** | Not part of the Spring build; a reference `deploy/nginx/forma.conf` is produced in Phase 6 and documented. |

---

## 3. Phases

### Phase 0 — Analysis and architecture (current)

**Deliverables:** `docs/PROJECT_STRUCTURE.md`, `docs/SECURITY.md`, `docs/API_DESIGN.md`,
`docs/DATABASE.md`, `docs/IMPLEMENTATION_PLAN.md`; architecture summary, ER model,
JSONB and snapshot strategy, Admin/Public split, media architecture, frontend mapping,
conflict list, open decisions.

**Tests:** none (no code). **Exit criteria:** user approves the documents and D1–D10.

---

### Phase 1 — Spring Boot foundation

**Depends on:** Phase 0 approval, D1.

**Deliverables**
- `pom.xml`: Spring Boot 3.5.x parent, group `com.cms`, artifact `cms-backend`; starters
  web, data-jpa, validation, security (wired but permissive only for the health route),
  flyway, postgresql driver, actuator, springdoc; test starters (JUnit 5, Mockito,
  Spring Boot Test, Security Test, Testcontainers PostgreSQL).
- Package skeleton `com.cms.*` with `CmsApplication` (and removal of the scaffolded
  `com.example.cmsbackend` package), `@EnableJpaAuditing`, `@EnableScheduling`,
  `@ConfigurationPropertiesScan`.
- `application.yml`, `application-dev.yml`, `application-prod.yml`; `.env.example`;
  `docker-compose.dev.yml` (PostgreSQL 16, named volume, media bind mount placeholder).
- `common.response` (`ApiResponse`, `PageResponse`, `ErrorBody`), `common.exception`
  (`ApiException`, `ErrorCode`, `GlobalExceptionHandler`), request-id filter.
- `config`: Jackson (ISO-8601, no timestamps-as-numbers, fail on unknown properties),
  OpenAPI metadata, CORS properties.
- `V1__baseline.sql`: `pgcrypto`, `users`, `roles`, `permissions`, `role_permissions`,
  `settings` singleton, seed roles/permissions/settings.
- `GET /api/v1/admin/health` returning app + DB status, `GET /actuator/health`.
- Test: `CmsApplicationIT` (context loads on Testcontainers), `FlywayMigrationIT`
  (schema applies twice cleanly, seed counts correct), `HealthControllerIT`.

**Gate:** `mvn -q verify` green with Docker available; app starts on `dev` against
compose Postgres; Flyway logs show `V1` applied.

**Risks:** Docker/Testcontainers not available on this Windows host → the gate needs
Docker Desktop with WSL2 backend; if unavailable, report it instead of mocking the DB.

---

### Phase 2 — Security and authentication

**Depends on:** Phase 1.

**Deliverables**
- `security/`: `SecurityConfig` (stateless session, cookie JWT, CSRF double-submit,
  CORS, entry point, access-denied handler), `JwtService`, `JwtAuthenticationFilter`,
  `CookieFactory`, `CmsUserDetailsService`, `CurrentUser`, `AuthorizationService`.
- `auth/`: `AuthController`, `AuthService`, `RefreshTokenService` (rotation, families,
  reuse detection), `PasswordResetService`.
- `V2__auth_tokens.sql`; `User` entity with BCrypt(12); bootstrap admin runner.
- Rate limiter (in-memory) for auth endpoints; security logger.
- Tests: unit (JWT expiry/tamper/stale `tv`, rotation, reuse, hash-only storage) and
  integration (login cookies and attributes, identical failure responses, lockout,
  refresh rotation, concurrent refresh, reuse revokes family, logout, CSRF matrix,
  CORS matrix, password change revocation).

**Gate:** security test suite green; no endpoint outside the §4.2 list is reachable
anonymously (asserted by an integration test that walks the mappings).

---

### Phase 3 — Users, roles, permissions

**Depends on:** Phase 2.

**Deliverables**
- `permission/` catalog seeding and read API; `role/` CRUD with permission replacement
  and in-use guards; `user/` CRUD, activation, role assignment, session revocation.
- Method security on every admin endpoint of these modules; permission matrix endpoint.
- `V3__identity_refinements.sql` (only if needed — e.g. indexes, `system` flags).
- Tests: RBAC matrix (author/editor/admin/super-admin/custom role), self-modification
  guard, role deletion guard, permission change takes effect without re-login, 401/403
  envelopes.

**Gate:** every admin route has an explicit `@PreAuthorize` (asserted by a test that
reflects over handler methods and fails on a missing annotation).

---

### Phase 4 — Content modeling

**Depends on:** Phase 3.

**Deliverables**
- `contenttype/`: content type + field CRUD, field-key immutability, type immutability
  once entries exist, schema versioning, `content_type_versions` snapshots.
- `component/`: component CRUD, cycle detection, depth limit, usage query.
- `V4__content_model.sql`.
- Tests: field validation config round-trip, duplicate `uid`/`apiId`, key stability
  under label rename, cycle rejection, depth rejection, schema version increments,
  deletion guards.

**Gate:** schema JSON written by the tests round-trips to the exact frontend `Schema`
shape (asserted against a fixture copied from `types/content.ts`).

---

### Phase 5 — Content entries

**Depends on:** Phase 4.

**Deliverables**
- `entry/`: CRUD, JSONB persistence, `FieldValueValidator`, relation and media
  reference maintenance, revisions, pagination/filter/sort/search, localization groups.
- `V5__entries.sql`.
- Tests: JSONB round-trip of every field type, required/limits/options/precision,
  relation cardinality + reverse lookup, media refs, pagination boundaries, sort
  allowlist, filter operators, `409 CONCURRENT_MODIFICATION` under optimistic lock,
  unmapped legacy keys preserved, entry size limit.

**Gate:** real PostgreSQL only (Testcontainers); no test asserts database behaviour
against mocks.

---

### Phase 6 — Media

**Depends on:** Phase 5 (reference guard).

**Status: complete** — implementation report in §14.

**Deliverables**
- `media/`: `FileStorage` (root from config, date dirs, UUID names, atomic move,
  containment checks), `FileTypeDetector` (magic bytes), upload/read/update/delete,
  public URL building, private streaming, replace, usage guard.
- `V6__media.sql`; `deploy/nginx/forma.conf`; storage docs in `docs/MEDIA.md` (short,
  operational: root, permissions, Nginx mapping, backup).
- Tests: valid uploads per type, extension/MIME mismatch rejected, oversize rejected,
  traversal filenames rejected (`../../x`, `..\\x`, absolute paths), private asset 401
  anonymously, delete guard on published references, orphan cleanup, `Range` download.

**Gate:** files land under the configured temp root in tests and are removed afterwards;
no absolute path appears in any response (asserted).

---

### Phase 7 — Publishing and localization

**Depends on:** Phase 5 (entries), Phase 6 (public media URLs).

**Status: complete — awaiting review.** Implementation report in §15.

**Deliverables**
- `publishing/`: status machine, submit/approve/reject/publish/unpublish/archive,
  scheduling service + `@Scheduled` worker, review queue and scheduled list endpoints,
  `published_data` snapshotting, `entry_versions` on publish.
- `delivery/`: public API (content types, documents by slug, locales), field allowlist,
  query limits, ETag, caching headers. Public menu/settings routes are deferred to Phase 8.
- `locale/`: locale CRUD with fallback rules.
- `V7__publishing.sql`.
- Tests: every valid and invalid transition, self-approval rule, double publish is
  idempotent, scheduler publishes due entries exactly once under two concurrent ticks,
  cancel/reschedule, public API hides drafts/scheduled/archived, unpublished slug 404,
  field allowlist cannot widen, complexity limits, locale fallback, V6→V7 preservation.

**Gate:** a full lifecycle test (create → edit → submit → approve → publish → edit
draft → public still serves old snapshot → republish → public serves new snapshot).

---

### Phase 8 — Remaining modules

**Depends on:** Phase 7 (events for webhooks).

**Deliverables**
- `menu/` (tree CRUD, depth/cycle guards), `settings/` (singleton, validation, public
  subset), `apiclient/` (create/rotate/revoke, hashed secret, scopes, last-used),
  `webhook/` (endpoints, encrypted secret, HMAC signing, async delivery, retries,
  SSRF guard, delivery history), `activitylog/` (event listener + read API).
- `V8__remaining_modules.sql`; `docs/openapi.json` export.
- Redis: **not** implemented; `docs/REDIS_PLAN.md` records the integration points
  (cache keys, rate-limit migration, scheduler lock) for the later phase.
- Tests: menu tree round-trip and cycle rejection, settings validation, API client
  token shown once and never again, revoked client 401, scope enforcement, webhook
  signature verification, SSRF block (loopback/private/redirect), retry backoff
  scheduling, activity log redaction (no secrets in metadata).

**Gate:** full module suite green; OpenAPI document validates (`swagger-cli`-free:
assert it parses and contains every controller path).

---

### Phase 9 — Frontend integration

**Depends on:** Phase 8, D8 approval.

**Deliverables (backend side)**
- Adjustments required by real frontend usage discovered during integration (small,
  additive changes; anything larger is proposed first).
- CORS dev origin, cookie settings for `localhost:3000`, dev seed data endpoint? (no —
  a documented SQL seed script instead).

**Deliverables (frontend side, only after explicit approval)**
- `lib/content/http-repository.ts` implementing `ContentRepository` (v1 diff-based) and
  the proposed v2 resource methods; `lib/api/client.ts` (fetch wrapper, CSRF header,
  credentials, 401 → refresh → retry once).
- Replace prototype auth, media library seed data, activity log derivation, scheduling
  dialog, and API-client token display.
- Verify: login, dashboard, content CRUD, modeling, media upload, publishing,
  review queue, scheduled publications, users, roles, settings, menus, API management,
  webhooks, activity logs.

**Gate:** `npm run build` and `npm run lint` on the frontend; manual walkthrough of each
screen against the running backend; documented list of anything not verified.

---

### Phase 10 — Final QA (completed 2026-12-08)

**Deliverables**
- Full `mvn verify` (unit + integration + Testcontainers), Flyway migration test from
  empty and from the previous version, N+1 review with SQL logging on list endpoints,
  transaction-boundary review, authorization audit (every controller method has a
  permission or is deliberately public), dependency vulnerability check
  (`mvn dependency:tree` review + documented known CVEs), configuration-profile audit,
  Docker compatibility check.
- `docs/README.md` (run, configure, deploy), deployment instructions (env vars, Nginx,
  media volume, backups), unresolved limitations list.
- Fix everything critical/major found; report anything left as a limitation.

**Gate:** no known critical/major defect; all documented tests pass; `openapi.json`
regenerated and committed.

---

## 4. Cross-phase testing matrix (minimum)

| Area | Unit | Integration (Testcontainers) |
| --- | --- | --- |
| Password hashing/verification | ✓ | — |
| JWT issue/validate/expire/tamper | ✓ | ✓ (MockMvc) |
| Refresh rotation/reuse/concurrency | ✓ | ✓ |
| Logout/revocation | — | ✓ |
| CSRF/CORS | — | ✓ |
| Permission checks per module | — | ✓ |
| Content type validation | ✓ | ✓ |
| JSONB entry persistence | — | ✓ |
| Relations and media refs | — | ✓ |
| Media upload/traversal/MIME | ✓ (detector) | ✓ |
| Publishing transitions/scheduler | ✓ (state machine) | ✓ |
| Locales/fallback | — | ✓ |
| Pagination/filter/sort | — | ✓ |
| Webhooks/HMAC/SSRF | ✓ | ✓ (mock HTTP server) |
| API clients | ✓ (hash) | ✓ |
| Activity log redaction | ✓ | ✓ |
| Migrations | — | ✓ |

---

## 5. Dependency and risk register

| Risk | Impact | Mitigation |
| --- | --- | --- |
| Spring Boot 4.2 scaffold vs required 3.x | Phase 1 blocked until D1 approved | Rewrite `pom.xml`/package in Phase 1; nothing else depends on the scaffold |
| Docker daemon unavailable on the dev host | Testcontainers gate cannot run | Start Docker Desktop; if it stays unavailable, report as a blocker rather than substituting H2 (see §6) |
| Frontend bulk-write contract | Lost updates / slow saves | Diff-based adapter + optimistic locking; v2 contract proposed in Phase 9 |
| Media on the F: drive via WSL bind mount | File permissions/performance issues | Root is configurable; test with a temp dir; document WSL mount options (`metadata`, `uid/gid`) |
| JSONB filtering performance | Slow admin lists | Allowlisted filters + per-type GIN index only with `EXPLAIN` evidence |
| Scheduler duplication if scaled out | Double publish | Conditional update is idempotent; Redis lock documented for scale-out |
| fa-IR/RTL content | Validation and encoding issues | UTF-8 everywhere, locale tests with Persian values, no ASCII assumptions in slugs (slugs are ASCII, titles are not) |
| Schema type changes on live data | Silent data loss | Type change rejected once entries exist; explicit migration flow |

---

## 6. Development host readiness (checked 2026-12-04)

| Requirement | State | Action for Phase 1 |
| --- | --- | --- |
| JDK 21 | Installed at `C:\Software\openjdk-21.0.1` and exported as `JAVA_HOME`; the `java` on `PATH` is still 1.8.0_361 | Use `./mvnw` (it honours `JAVA_HOME`) or prefix commands with `"$JAVA_HOME/bin/java"`. No system change is made by the build. |
| Maven | Not on `PATH`; `mvnw` 3.3.4 resolves Maven 3.10.2 and runs on JDK 21 (verified) | Always use `./mvnw`; no system install needed. |
| Docker CLI | 29.9.3 installed | — |
| Docker daemon | Now running (Docker Desktop, engine 29.9.3) | Testcontainers runs `postgres:16-alpine` locally; no H2 fallback exists. |
| PostgreSQL | Provided by `docker-compose.dev.yml` (Phase 1) | — |

---

## 7. Definition of done per phase

- Code compiles with `-Xlint` clean and no suppressions added to silence warnings.
- The phase's tests pass on a clean database; failures are reported, not bypassed.
- Every new endpoint appears in OpenAPI with its permission documented.
- Docs updated (`PROJECT_STRUCTURE.md` only if structure changed, `SECURITY.md` only if
  a security rule changed, `API_DESIGN.md` for contracts, `DATABASE.md` for schema).
- File inventory (created/modified) and test totals reported by the tool output.
- Explicit statement of anything not verified.
- **Stop and wait for approval.**

---

## 8. Phase 1 report (2026-12-04)

**Status: complete — awaiting review.** `./mvnw -B verify` → **BUILD SUCCESS**.

| Acceptance criterion | Result | Evidence |
| --- | --- | --- |
| Spring Boot 3.5.16 and Java 21 | Done | `pom.xml`; `spring-boot:3.5.16:repackage` in the build log |
| Maven dependencies compatible and resolved | Done | Build success, dependency BOM manages Testcontainers 1.21.x |
| PostgreSQL 16 connection working | Done | Dev startup against Compose `postgres:16-alpine` (16.16) |
| Flyway configured and first migration executed | Done | `Successfully applied 1 migration to schema "public", now at version v1` |
| JPA configured with `ddl-auto: validate` | Done | `application.yml`; startup validated against the migrated schema (no entity yet) |
| Development, test and production profiles | Done | `application-dev.yml`, `application-test.yml`, `application-prod.yml`; prod has no defaults |
| Global exception handling | Done | One `GlobalExceptionHandler`, exercised by 5 unit tests |
| Standard API response structure | Done | `ApiResponse`, `PageResponse`, `ApiError`/`ErrorBody`/`FieldError` |
| Validation and error response handling | Done | `error.fields[]` assertion for bean validation; 400/404/409/500 mappings tested |
| Swagger/OpenAPI accessible | Done | `/swagger-ui/index.html` 200, `/v3/api-docs` 200 |
| Health endpoint working | Done | `/api/v1/admin/health` 200 and `/actuator/health` `{"status":"UP"}` |
| Docker Compose development environment | Done | `docker compose -f docker-compose.dev.yml up -d`; container healthy |
| Testcontainers PostgreSQL integration test passing | Done | 16 integration tests, 0 failures, 0 skipped |
| All Phase 1 tests passing | Done | 21 tests total: 5 unit + 16 integration |
| Documentation updated | Done | D1/D4/D5 amendments, profiles, seed matrix, new `docs/DEVELOPMENT.md` |

Dev health response (live):

```json
{
  "data": {
    "status": "UP",
    "database": { "status": "UP", "product": "PostgreSQL 16.16", "latencyMs": 12 },
    "checkedAt": "2026-12-04T10:10:36Z"
  },
  "meta": {
    "requestId": "f69db52d-98bc-4cc8-9174-dece2daac8b2",
    "timestamp": "2026-12-04T10:10:36Z"
  }
}
```

### 8.1 Known limitations and notes for review

1. **Dev database port is 5433.** This workstation already runs a native PostgreSQL on
   5432, which silently answered the application's connection with a different password.
   Compose publishes `${CMS_DB_PORT:-5433}` and the dev profile defaults to that URL.
2. **`/api/v1/admin/health` is public in Phase 1.** Phase 2 decides whether the admin
   surface keeps an anonymous health probe or moves it behind `settings:read`.
3. **Security is a baseline only.** Stateless, deny-by-default, CSRF cookie repository,
   JSON 401/403 handlers. Login, JWT, refresh rotation and permission checks are Phase 2;
   no endpoint other than health, actuator and OpenAPI is reachable anonymously (asserted).
4. **Media stays on the host.** The application runs from Maven/IDE, so Compose mounts no
   media volume; `MEDIA_ROOT` points at the host path. A bind mount arrives only if the
   backend is containerized later (not part of v1).
5. **Integration tests share one container per JVM.** They fail (not skip) when Docker is
   unavailable; `postgres:16-alpine` is pulled on first run.
6. **`spring.profiles.active` has no default.** A process started without a profile has no
   datasource and fails fast instead of using dev credentials.
7. **Rich-text sanitization is documented, not implemented.** It belongs to the `delivery`
   module in Phase 7 and adds jsoup at that point.

---

## 9. Phase 2 report (2026-12-04)

**Status: complete — awaiting review.** `./mvnw -B verify` → **BUILD SUCCESS**, 80 tests
(29 unit + 51 Testcontainers integration), 0 failures, 0 skipped.

| Deliverable | Result |
| --- | --- |
| HS256 access tokens (10 min, `sub/tv/fam/jti/iat/exp/iss/aud`, 30 s skew) | Done — `JwtService`, 8 unit tests (round-trip, tamper, wrong secret/issuer, expiry, short/missing secret) |
| Access + refresh cookies (`HttpOnly`, `SameSite=Lax`, refresh scoped to `/api/v1/auth`) | Done — `CookieFactory`; attributes asserted on `Set-Cookie` |
| Refresh rotation, family tracking, 10 s grace, reuse detection, concurrency | Done — `RefreshTokenService`; replay outside grace revokes the family, two concurrent refreshes yield exactly one 204 |
| Refresh tokens stored as SHA-256 only | Done — asserted no row contains the raw value |
| Login lockout (5 failures / 15 min → 15 min) and generic failures | Done — identical 401 body for unknown user, wrong password and inactive user; 6th attempt 429 `ACCOUNT_TEMPORARILY_LOCKED` |
| BCrypt strength 12, password policy (12+, 72-byte limit, common, equals email) | Done — `SecurityBeans`, `PasswordPolicy`; bootstrap hash asserted `$2…$12$` |
| CSRF double-submit + independent Origin/Referer check | Done — token-missing 403 `CSRF_TOKEN_INVALID`, foreign/missing origin 403 `CSRF_ORIGIN_MISMATCH`, login/refresh/reset exempt; the origin check keys off cookies only, so a bearer header never exempts a cookie-authenticated request |
| RBAC from database grants, `manage` implies all, write implies read | Done — `Authorities`; effective permissions re-read per request (grant takes effect without re-login) |
| `GET /api/v1/admin/health` behind `settings:read` | Done — 401 anonymous, 403 for author, 200 for editor/super-admin |
| `/actuator/health` public and minimal | Done — `{"status":"UP"}` with no components |
| Auth API (`login`, `refresh`, `logout`, `me`, `csrf`, `permissions`, `change-password`, `forgot-password`, `reset-password`) | Done — `AuthController` |
| Password reset tokens (32 bytes, SHA-256, 30 min, single use) | Done — always-202 request, single-use and expiry tests; consumption takes a `SELECT … FOR UPDATE` row lock so concurrent submissions succeed exactly once; password write, consumption and revocation of every refresh family commit in one transaction |
| Bootstrap super-admin | Done — only while `users` is empty, policy-checked, password never logged |
| `V2__auth_tokens.sql` | Applied on the existing dev database (`now at version v2`) |

**Live dev verification:** login as the bootstrapped super-admin returned 200 with cookies;
`/api/v1/auth/me` returned the role and effective permissions; anonymous
`/api/v1/admin/health` returned 401 and the authenticated call 200 with `PostgreSQL 16.16`;
`/actuator/health` stayed public.

### 9.1 Known limitations

1. **`activity_logs` writes are Phase 8.** AUTH events are recorded by the dedicated
   `SECURITY` logger (ids and hashes only); the table lands with the activity-log module.
2. **API-client bearer authentication is Phase 8.** The CSRF origin filter already exempts
   bearer requests, but no client can authenticate yet.
3. **No email delivery (D6).** Reset tokens are surfaced only in the dev log
   (`cms.security.reset.log-tokens=true` in `dev`, never in `prod`).
4. **Lockout and rate limiting are in-memory** (single instance), as planned; Redis moves
   them without changing the contract.
5. **No token for the SPA bootstrap in the login response.** The dashboard must call
   `GET /api/v1/auth/csrf` before its first write, and every cookie-authenticated write
   must send `Origin` from the allowlist.

### 9.2 Review hardening (2026-12-04)

Three findings from the Phase 2 security review were fixed before approval:

1. **Reset now ends every session.** `PasswordResetService` calls
   `RefreshTokenService.revokeAllSessions(…, PASSWORD_CHANGED)` inside the same
   transaction as the password write and the token consumption. A refresh token issued
   before the reset is rejected afterwards and every row for the user ends up revoked.
   Covered by `PasswordResetIT.resetRevokesEveryRefreshTokenIssuedBeforeIt` (two
   sessions, both refused, zero unrevoked rows).
2. **Single-use tokens are lock-serialized.** `resetPassword` reads the token with
   `SELECT … FOR UPDATE` (`PasswordResetTokenRepository.findByTokenHashForUpdate`), so a
   concurrent submission blocks until the winner commits and is then rejected. Covered by
   `PasswordResetConcurrencyIT.concurrentResetsWithTheSameTokenSucceedExactlyOnce`, which
   drives two threads through the service against PostgreSQL with a start barrier and
   asserts exactly one 204 and one 400 `INVALID_RESET_TOKEN`.
3. **Bearer headers no longer weaken CSRF.** `CsrfOriginFilter` exempts a request only
   when it carries no session cookie; an `Authorization: Bearer` header never skips the
   origin check. This keeps cookie-authenticated requests protected and remains correct
   for Phase 8 API-client bearer authentication. Covered by
   `CsrfCorsIT.bearerHeaderDoesNotExemptCookieAuthenticatedWritesFromOriginChecks` and
   `CsrfCorsIT.bearerOnlyRequestIsNotSubjectToTheOriginCheck`.

`./mvnw -B verify` after these changes: **BUILD SUCCESS**, 84 tests (29 unit + 55
integration).

---

## 10. Phase 3 report (2026-12-04)

**Status: complete — awaiting review.** `./mvnw -B verify` → **BUILD SUCCESS**, 119 tests
(29 unit + 90 Testcontainers integration), 0 failures, 0 skipped.

| Deliverable | Result |
| --- | --- |
| Permission catalog read API | Done — `GET /api/v1/admin/permissions` (`roles:read`) returns 13 modules × 7 actions (91 keys) read from the seeded table with frontend labels |
| Role CRUD | Done — list/detail/create/replace/delete at `/api/v1/admin/roles`; `id` = role code; optional code slugified from the name; codes immutable |
| Permission replacement | Done — `PUT /roles/{code}` replaces the whole grant set in one transaction (`delete` + batch `insert`) |
| Role-in-use deletion guard | Done — `409 ROLE_IN_USE` when assigned, `409 CONFLICT` for system roles, backed by `ON DELETE RESTRICT` |
| User CRUD | Done — paged list with `search`/`roleId`/`active`, detail, create (`201`), partial update, soft delete (`204`) |
| Activation / deactivation | Done — create without a password stores an unusable hash and issues a single-use activation token; deactivation bumps `token_version` and revokes every refresh family |
| Role assignment | Done — `PATCH /users/{id}` `roleId` (role code); bumps `token_version` so the access token goes stale and refresh picks up the new role |
| Session revocation | Done — `POST /users/{id}/revoke-sessions` (`users:manage`), plus admin reset (`POST /users/{id}/reset-password`) |
| Method security on every admin endpoint | Done — explicit `@PreAuthorize` on all 13 handlers; reflection gate added |
| Permission matrix | Done — `GET /api/v1/admin/permissions`; the authenticated `GET /api/v1/auth/permissions` is unchanged |
| `V3__identity_refinements.sql` | **Not needed** — `V1` already has roles/permissions/grants and the restrictive role FK; `V2` already provides hashed single-use tokens, reused for activation. Applied migrations untouched. |
| RBAC integration tests | Done — author, editor, administrator, super-admin and a custom role across users, roles and permissions endpoints |
| Self-modification protection | Done — own role change, own deactivation and self-delete → `403 SELF_MODIFICATION_FORBIDDEN` |
| Permission change without re-login | Done — `PermissionChangeEffectIT` revokes and restores a grant against one live session |
| Standard 401/403 | Done — anonymous `401 UNAUTHORIZED`, unpermitted `403 ACCESS_DENIED`, both in the standard envelope |

**Test additions (6 integration classes, 35 tests):** `AdminEndpointAuthorizationIT` (1),
`PermissionCatalogIT` (3), `RoleManagementIT` (11), `UserManagementIT` (14),
`RbacMatrixIT` (5), `PermissionChangeEffectIT` (1). Existing Phase 1/2 tests are unchanged
and still green.

**Anti-escalation refinement (documented in SECURITY §5.2/§18 Phase 3):** a caller may
grant or assign only permissions it holds; `roles:manage` is the escape hatch. This is a
strengthening of the existing §5.2 rule (which named only `roles:manage` grants) and is
what stops an `administrator` from handing out `users:manage` or `roles:manage`.

**Documented deviation:** self-modification answers `403 SELF_MODIFICATION_FORBIDDEN`
(API_DESIGN §2) rather than the `409` noted in the earlier §5.2 text; SECURITY §5.2 was
amended to match.

### 10.1 Known limitations

1. **No email delivery (D6).** Activation and admin reset tokens are returned only when
   `cms.security.reset.expose-token=true` (dev/test); in production the account must be
   created with a password until the email phase lands.
2. **Role grant edits do not bump tokens.** That is intentional (permissions are read per
   request, so revocation is immediate), but the target user's browser keeps a valid
   access token until it expires; only authority changes.
3. **`activity_logs` writes remain Phase 8.** User/role changes are not yet recorded in
   the activity table; the `SECURITY` logger records authentication events only.
4. **In-memory lockout/rate limiting** is unchanged from Phase 2 (single instance).

---

## 11. Phase 3 development tooling (same change)

- Root `README.md`: overview, stack, prerequisites, configuration, Compose, run/test,
  URLs, database details, pgAdmin walkthrough and links to `docs/`.
- `docker-compose.dev.yml`: added **pgAdmin 4** (`dpage/pgadmin4:9`) as a development-only
  service. Published on `127.0.0.1:${PGADMIN_PORT:-5050}:80`, waits for the PostgreSQL
  healthcheck, uses `PGADMIN_DEFAULT_EMAIL`/`PGADMIN_DEFAULT_PASSWORD`, and keeps its
  configuration in the `forma-cms-pgadmin-data` volume. The PostgreSQL service, its port
  mapping and `forma-cms-postgres-data` are unchanged. Production manifests do not
  include pgAdmin.
- `.env.example`: added the pgAdmin development placeholders.

---

## 12. Phase 4 report (2026-12-05)

**Status: complete — awaiting review.** `./mvnw -B verify` → **BUILD SUCCESS**, 160 tests
(29 unit + 131 Testcontainers integration), 0 failures, 0 errors, 0 skipped.

| Deliverable | Result |
| --- | --- |
| Content type CRUD | Done — `/api/v1/admin/content-types` list/get/create/replace/delete; `kind` accepts and returns the frontend strings; `uid`/`apiId` unique and immutable |
| Field CRUD + validation config | Done — `POST /{uid}/fields`, `PUT /{uid}/fields` (replace/reorder), `PUT /{uid}/fields/{key}`, `DELETE /{uid}/fields/{key}`; 22 frontend field types with strict per-type property rules |
| Field-key immutability | Done — keys are immutable; a mismatched body key answers `409 FIELD_KEY_IMMUTABLE`; renaming a label never changes the key |
| Structural immutability | Done — once entries exist, type changes/removals/deletion are rejected; the check is behind `EntryUsagePort` and proven with a stubbed adapter |
| Schema versioning | Done — create writes version 1; structural changes bump and append snapshots; label-only edits do not; history is append-only |
| `content_type_versions` snapshots | Done — full API document stored as JSONB, unique `(content_type_id, version)`, written in the same transaction |
| `V4__content_model.sql` | Done — additive tables `content_types`, `content_type_fields`, `content_type_versions` with FKs, checks, unique keys, JSONB and query indexes; V1–V2 untouched |
| Component CRUD | Done — `/api/v1/admin/components` list/get/create/replace/delete, fields replaceable |
| Cycle detection | Done — self, direct and indirect cycles rejected with `422 COMPONENT_CYCLE` before persisting |
| Nesting depth | Done — maximum 5 component levels (`422 COMPONENT_DEPTH_EXCEEDED`), including when a content type references a deep chain |
| Component usage query | Done — `GET /components/{uid}/usage` in one SQL statement, `component` and `dynamic-zone` modes |
| Component deletion guard | Done — `409 CONFLICT` while a schema field references it |
| Frontend compatibility gate | Done — `FrontendSchemaCompatibilityIT` posts a fixture copied from `types/content.ts` (23 fields, all 22 types, components, dynamic zone, relation, Persian labels) and compares every property after the round trip |
| Migrations | Done — clean database reaches V4; a V1+V2 database upgrades in place with users, roles, permissions, grants and settings preserved (`ContentModelMigrationIT`) |

**New endpoints and permissions**

| Endpoint group | Permissions |
| --- | --- |
| `/api/v1/admin/content-types` (+ `/fields`, `/versions`) | `content-types:read`, `content-types:create`, `content-types:update`, `content-types:delete` |
| `/api/v1/admin/components` (+ `/fields`, `/usage`) | `components:read`, `components:create`, `components:update`, `components:delete` |

All handlers are documented in OpenAPI; anonymous requests answer `401`, a user without
the grant answers `403`, and the reflection test covers the new controllers.

**Test additions (7 integration classes, 41 tests):** `ContentTypeCrudIT` (12),
`ContentTypeFieldIT` (10), `SchemaVersioningIT` (5), `ComponentIT` (10),
`EntryImmutabilityIT` (2), `FrontendSchemaCompatibilityIT` (1),
`ContentModelMigrationIT` (1). `FlywayMigrationIT` now asserts V4 and the new tables;
`AdminEndpointAuthorizationIT` asserts the new controllers are covered (≥ 20 handlers).
Existing Phase 1–3 tests are unchanged and still green.

**Query review.** Listing content types uses one fetch-join query (`EntityGraph`), the
component usage query is a single statement, and version history is a projection that does
not load snapshots — no N+1 in the new list/usage paths.

### 12.1 Known limitations

1. **Entries are Phase 5.** No entry table exists yet; the structural guards are wired
   through `EntryUsagePort`, whose Phase 4 adapter reports “no entries”. The guard tests
   replace it with a stub that reports entries, so Phase 5 only swaps the adapter.
2. **No public delivery.** `/api/v1/public/content-types` and field allowlists are Phase 7
   and remain unimplemented.
3. **Full-list schemas.** Content-type/component lists return complete definitions without
   pagination, by design (schema documents are small); only `kind`/`search` filter.
4. **No force deletion.** There is no `?force=true` escape hatch for content types or
   components; destructive deletes wait for the relation/usage guards to clear.
5. **Activity logging** for schema changes remains Phase 8.
6. **Components are created bottom-up.** A component reference must already exist; the
   cycle/depth validator never persists a partial graph.

### 12.2 Phase 4 review fixes (2026-12-05)

Focused follow-up to `6f2f723`, no new module or Phase 5 work.

| Fix | Result |
| --- | --- |
| Component usage labels | `SchemaUsageRepository` now selects `ct.name as content_type_name` and `f.name as field_name`; the mapper reads each alias. `ComponentIT` asserts `fieldName` is `SEO`/`Blocks` while `contentTypeName` is `Usage`, for both `component` and `dynamic-zone` usages |
| Frontend `legacy` metadata | `Schema.legacy` and `FieldDef.legacy` are accepted on create/update, stored in the existing V4 JSONB columns, returned on read, and included in version snapshots. Validated as opaque `Record<string,string>` (≤ 50 entries, key ≤ 64, value ≤ 2000) and treated as non-structural metadata |
| Compatibility fixture | `frontend-schema.json` now carries schema-level `legacy` (`migratedFrom`, `sourceSystem`, `importedAt`) and field-level `legacy` (`importedAs`, `originalType`); `FrontendSchemaCompatibilityIT` asserts both through create → read → typed deserialization → reserialization |
| Graph serialization | Every schema-graph write takes `pg_advisory_xact_lock` before the content-type row lock. The whole resulting graph is validated (cycles and max depth 5, including ancestors deepened by the new edge), so concurrent writers cannot commit a cycle or an over-deep chain |
| Deletion-guard races | Relation-target and component deletion guards run under the same advisory lock as reference creation; a create and a delete cannot interleave into a dangling reference |
| Concurrency tests | `SchemaConcurrencyIT` (4 tests) races cross-references, depth-increasing edges, relation-create vs target-delete, and component-reference-create vs component-delete; each asserts exactly one commit and a consistent database |

`./mvnw -B verify` → **BUILD SUCCESS**, 165 tests (29 unit + 136 Testcontainers
integration), 0 failures, 0 errors, 0 skipped. The dev database remains on V4 with its
identity and content-model data intact (no schema change in this fix).

---

## 13. Phase 5 report (2026-12-06)

**Status: complete — awaiting review.** `./mvnw -B verify` → **BUILD SUCCESS**, **185 tests**
(32 unit + 153 Testcontainers integration), 0 failures, 0 errors, 0 skipped.

| Deliverable | Result |
| --- | --- |
| `entry/` module | Done — `api`, `dto`, `domain`, `repository`, `service`, `mapper`; entries reference an existing content type and configured locale; collection and single types share the same write path |
| `V5__entries.sql` | Done — append-only `locales` (+ `en`/`fa-IR` seed), `entries`, `entry_versions`, `entry_relations`, `entry_media_refs`; FKs, checks, unique translation/slug keys, JSONB GIN and query indexes; V1–V4 untouched |
| JSONB persistence | Done — `data` is the working document, `published_data` exists but is never written; every read returns unknown/`__` keys unchanged |
| `FieldValueValidator` | Done — all 22 frontend types, required/empty, text lengths, numeric bounds/precision, dates, email/URL/colour/UID formats, options, multi-value arrays, media reference shape, relation cardinality/targets, components/dynamic zones (depth ≤ 5); `422 ENTRY_VALIDATION_FAILED` with `error.fields[]` paths; direct unit tests call the service without MockMvc |
| Relations | Done — client ids are re-checked against `entries` and the target content type; cardinality enforced; rows replaced atomically with the document; reverse lookup paged; source deletion cascades and target deletion is `409` |
| Media references | Done — `{id, alt?}` references mirrored to `entry_media_refs` with field/item index; no FK or existence claim until Phase 6 (documented boundary) |
| Localization groups | Done — `translation_group_id` is the stable relationship, one entry per `(group, locale)`, `GET/POST /{id}/translations`; slug matching is not used; locale CRUD remains Phase 7 |
| Revisions | Done — immutable snapshot on every create/update with `schema_version`, status and author; history and single-revision retrieval; latest 50 retained |
| Optimistic locking | Done — `@Version` + `SELECT … FOR UPDATE`; stale `version` or `If-Match` answers `409 CONCURRENT_MODIFICATION`; revision/relation/media writes roll back with the document |
| List/filter/sort/search | Done — 1-based paging with totals, allowlisted sort + `id` tiebreaker, search on title/slug, typed JSONB filters (`eq/ne/in/gt/gte/lt/lte/contains/exists`), numeric CAST guarded by `jsonb_typeof`, all values bound |
| Entry usage adapter | Done — `EntryUsageAdapter` replaces `NoEntriesUsage`; type/field guards now see real rows; component deletion also rejects components still present in stored block data |
| Size limit | Done — `cms.entries.max-data-bytes` (default 256KB), checked before persistence, `413 ENTRY_TOO_LARGE`; under/over tests |
| Documentation | Done — API, database, structure, security, implementation plan and README configuration updated |

**Endpoints and permissions**

| Endpoint | Permission |
| --- | --- |
| `GET /api/v1/admin/entries` | `content:read` |
| `GET /api/v1/admin/entries/{id}` | `content:read` |
| `POST /api/v1/admin/entries` | `content:create` |
| `PUT /api/v1/admin/entries/{id}` | `content:update` |
| `DELETE /api/v1/admin/entries/{id}` | `content:delete` |
| `GET /{id}/revisions`, `GET /{id}/revisions/{version}` | `content:read` |
| `GET /{id}/relations`, `GET /{id}/references` | `content:read` |
| `GET /{id}/translations` | `content:read` |
| `POST /{id}/translations` | `content:create` |

No permission catalog change was needed. Every handler carries `@PreAuthorize`, is in
OpenAPI (asserted), and anonymous/insufficient-permission tests cover each group.

**Tests added (20):** `EntryIT` (16), `FieldValueValidatorTest` (3), one extra
`ContentModelMigrationIT` V4→V5 case. `AdminEndpointAuthorizationIT` now also asserts the
entry controller is discovered, and `FlywayMigrationIT` asserts V5 plus the new tables.
Existing Phase 1–4 tests are unchanged and green.

**Migration verification.** A clean database migrates through V5 (`FlywayMigrationIT`); a
V1+V2 database upgrades with identity data intact and a V4 database upgrades with a
content type, field, schema version and component preserved (`ContentModelMigrationIT`).
The real dev database was upgraded in place from V4 to V5: users 1, roles 4,
permissions 91, grants 214, settings 1, probe content type v7/component v2 preserved, and
`locales = en, fa-IR`. The probes were deleted afterwards; no production data was
touched. The V4→V5 migration is additive, so no existing row is rewritten.

**Query and transaction review.** List pages use one count + one page-id query + one
`findAllById` batch (no per-row content-type load); relation/reference reads are single
joins; reverse lookup is paged. Entry writes take the row lock first, then validate and
write document, revision, relations and media in one transaction; the trigger-based
rollback test proves no partial derived rows survive.

### 13.1 Known limitations (Phase 5)

1. **No publishing or public API.** `published_data` is reserved and untouched; status
transitions, scheduling, publish/unpublish/archive and delivery remain Phase 7. Create and
update accept only `Draft` and reject other status values.
2. **Media existence is not checked.** `media_assets` does not exist yet. Phase 5 validates
   reference shape and the field's configured media kinds; the FK, asset lookup and media
   delete guard arrive with V6 without changing the entry API.
3. **No PATCH/duplicate/revision restore.** The Phase 5 brief required CRUD, history and
   lookups only; those operations are deferred rather than half-implemented.
4. **Locale management is Phase 7.** Only `en` and `fa-IR` are seeded; there is no locale
   CRUD or fallback delivery yet.
5. **Revision retention is 50 per entry** and pruned in the write transaction; published
   revisions are added in Phase 7 and must be exempted from pruning then.
6. **Single-instance locking.** Correctness relies on PostgreSQL row locks; there is no
   distributed lock, which matches the current single-instance deployment.
7. **Component-data scan on delete** uses `jsonb_path_exists` without a dedicated index;
   acceptable for current volumes and revisited if component deletion becomes hot.

---

## 14. Phase 6 report (2026-12-06)

**Status: complete — awaiting review.** `./mvnw -B verify` → **BUILD SUCCESS**, **209 tests**
(40 unit + 169 Testcontainers integration), 0 failures, 0 errors, 0 skipped.

| Deliverable | Result |
| --- | --- |
| `media/` module | Done — `api`, `dto`, `domain`, `repository`, `service`, `mapper`; no media repository is injected into another module |
| `V6__media.sql` | Done — append-only; `media_assets` with UUID PK, original/storage names, unique relative path, size, MIME, kind, visibility, metadata, SHA-256, dimensions, uploader, timestamps, soft delete and the required indexes; V1–V5 untouched |
| Phase 5 FK integration | Done — `entry_media_refs.json_path` added with a safe empty default; orphan check runs before `fk_entry_media_refs_asset` is added `NOT VALID`, then validated; `ON DELETE RESTRICT`; orphans fail V6 loudly |
| `FileStorage` / `LocalFileStorage` | Done — absolute configured root, `public/`+`private/` `yyyy/MM`, UUID filenames, `.staging`, containment/normalization checks, symlink rejection, atomic move with a documented fallback, compensation on failure |
| `FileTypeDetector` | Done — magic bytes, extension/MIME cross-check, explicit allowlist, image dimensions, OOXML ZIP inspection, UTF-8 text safety, empty/truncated/active-content rejection |
| Upload / replace | Done — servlet outer limit + `settings.max_upload_mb` (fallback `cms.media.max-upload-mb`), streaming SHA-256 and byte counting, pre-buffer size check, staged final move, DB/FS compensation, replacement keeps the asset id and removes the old file only after commit |
| Metadata and listing | Done — partial `PATCH` (alt/caption/description/visibility), search, kind/visibility/date filters, 1-based paging with totals, allowlisted sort + stable id tiebreaker, all values bound |
| Streaming and public access | Done — authenticated `/content` with full and `Range` responses, `206`/`Content-Range`, `Accept-Ranges`, `416`, safe disposition/type and `nosniff`; public files are the only static subtree; public URLs are origin-relative or configured base |
| Usage/deletion guards | Done — draft refs block ordinary deletion, `?force=true` requires `media:manage`, published refs always block, forced cleanup removes draft JSONB pointers and derived rows in the same transaction and preserves `entry_versions`; `409 MEDIA_IN_USE` lists referencing entries; security/audit logger event emitted |
| Media-kind guard | Done — entry writes now compare each reference with the asset's actual `MediaKind` and the field's `mediaTypes`; mismatch is `422 ENTRY_VALIDATION_FAILED` with `MEDIA_TYPE_NOT_ALLOWED` |
| Concurrency | Done — PostgreSQL transaction advisory locks keyed by asset UUID, sorted acquisition before entry rows; deletion locks advisory first, then the media row; a concurrent reference attempt waits and cannot commit a dangling reference |
| Cleanup | Done — bounded to `public/`, `private/` and `.staging`; configurable staging/orphan ages; never deletes assets merely because no entry references them; logs missing files and cleanup counts without client-visible paths |
| Nginx | Done — reference `deploy/nginx/forma.conf` proxies `/api/`, aliases only `__MEDIA_ROOT__/public/`, denies dotfiles/active extensions, disables listings, sets safe headers, forwarded headers and upload/timeouts; `private/` has no location |
| Documentation | Done — `docs/MEDIA.md`, API, database, security, structure, plan and README; `.env.example` media variables updated |

**Endpoints and permissions**

| Endpoint | Permission |
| --- | --- |
| `GET /api/v1/admin/media` | `media:read` |
| `GET /api/v1/admin/media/{id}` | `media:read` |
| `POST /api/v1/admin/media` | `media:create` |
| `PATCH /api/v1/admin/media/{id}` | `media:update` |
| `DELETE /api/v1/admin/media/{id}` | `media:delete` (+ `media:manage` for `force=true`) |
| `GET /api/v1/admin/media/{id}/content` | `media:read` |
| `POST /api/v1/admin/media/{id}/replace` | `media:update` |

Every handler has an explicit `@PreAuthorize`; all endpoints are asserted in OpenAPI.

**Storage layout.** `MEDIA_ROOT` is absolutized at startup. Bytes are stored as
`public/yyyy/MM/<uuid>.<ext>` or `private/yyyy/MM/<uuid>.<ext>` (relative paths only in
PostgreSQL), with `.staging/upload-*.tmp` during upload. The uploaded filename is metadata
only. The default visibility is `Private`; public URLs are emitted only for active Public
assets.

**Supported matrix.** JPEG (`.jpg`/`.jpeg`), PNG, GIF, WebP, PDF, DOCX, XLSX, PPTX, TXT,
CSV, MP3, WAV, M4A, MP4 and WebM — exact signatures, MIME and dimensions are in
`docs/MEDIA.md` §6. SVG, HTML, XML, other archives, macro-enabled Office files,
executables, empty/truncated files, extension/content mismatches and spoofed MIME types
are rejected with `415` (or `400` for an empty file).

**Tests added (24).** Unit: `FileTypeDetectorTest` (4) and `LocalFileStorageTest` (4).
Integration: `MediaIT` (12), `MediaCleanupIT` (1), `MediaConcurrencyIT` (1), the V5→V6
migration case in `ContentModelMigrationIT` (1) and the media-kind entry case in `EntryIT`
(1). Existing suites are unchanged and green. Coverage includes the detection matrix,
spoofing/oversize boundaries, traversal/absolute paths, symlinks, staging, metadata,
listing, duplicate checksums, replacement, authentication/permissions, ranges, forced and
published deletion, historical revisions, concurrency and V5→V6/FK validation.

**Migration verification.** `FlywayMigrationIT` reaches V6 from a clean database, checks
every table and the applied order `1,2,4,5,6`. `ContentModelMigrationIT` upgrades V1+V2
through V6, V4 through V6 and V5 through V6; the V5 case preserves entries, revisions,
relations and data before adding and validating the media FK. A re-run on an already-V6
schema executes zero migrations. No V1–V5 file was modified. The real development
database was also upgraded in place from V5 to V6: users 1, roles 4, permissions 91,
grants 214, settings 1 and the existing content/entry counts were unchanged; `media_assets`
was created and `fk_entry_media_refs_asset` is validated.

### 14.1 Known limitations (Phase 6)

1. **Filesystem and database writes are compensated, not atomic.** A crash between a
   successful final move and the database commit can leave a file with no row; a crash
   after a committed delete/replace can leave the old file behind. The cleanup job
   removes aged files with no active row, but there is no cross-store journal. Restoring
   only one store can leave broken references; see `docs/MEDIA.md` §9.
2. **Cleanup is age-based and scheduled.** A file is not deleted merely because no entry
   references it. A very recent orphan survives until the configured threshold; missing
   files for active rows are logged, not auto-repaired.
3. **The Nginx file is a reference, not a delivered site config.** Placeholders must be
   replaced and `nginx -t` run on the actual deployment; no Nginx binary was available in
   this workspace to validate syntax. The application's dev mapping is only for local
   `/media/**` testing.
4. **Detection is a conservative signature allowlist, not antivirus.** It rejects active
   formats and malformed/truncated files, but does not scan document macros or embedded
   payloads beyond the documented checks.
5. **Single-instance assumptions remain.** PostgreSQL advisory/row locks protect the
   documented races; there is no distributed lock for the cleanup scheduler.
6. **No persistent activity log.** Forced deletion emits a structured security/audit
   event; the `activity_logs` read model remains Phase 8 as planned.

---

## 15. Phase 7 report (2026-12-07)

**Status: complete — awaiting review.** `./mvnw -B verify` → **BUILD SUCCESS**, **227 tests**
(40 unit + 187 Testcontainers integration), 0 failures, 0 errors, 0 skipped.

| Deliverable | Result |
| --- | --- |
| `publishing/` module | Done — JDBC row-lock repository, single transactional state machine, review/approve/reject, publish/unpublish/archive, schedule/cancel/reschedule, paged review/scheduled lists and manual scheduler; entry does not depend on publishing |
| `V7__publishing.sql` | Done — append-only; `review_reason`, published-slug/due/published-revision/locale-fallback indexes and locale-code check; V5 publication columns preserved rather than recreated; V1–V6 untouched |
| Snapshots and revisions | Done — publish copies `data` to `published_data` and appends one immutable `published = true` revision in one transaction; repeated publish with unchanged data is a no-op; draft-only retention keeps the last 50 and never deletes a published revision |
| Scheduler | Done — `@Scheduled` fixed delay default 30s, configurable/enabled by property, batch 100, per-entry transaction, row lock plus due/status re-check, per-entry failure isolation and safe logging; manual `publishing:manage` tick |
| `delivery/` module | Done — dedicated read-only repository selecting only `published_data` for `status = PUBLISHED`; public types/documents/locales, public-field allowlist, bounded populate/filter/sort/page, ETag/304 and `Cache-Control: public, max-age=60` |
| Rich-text sanitization | Done — jsoup 1.18.3 conservative allowlist at response time, recursive through component/dynamic-zone values; stored JSONB/revisions unchanged and asserted |
| `locale/` module | Done — admin CRUD (`settings:read`/`settings:update`), code/direction/self-fallback/cycle validation, disable semantics, deletion guards with row locks, public enabled-locale list and bounded cycle-safe document fallback |
| Events | Done — after-commit lifecycle events for submit/approve/reject/publish/unpublish/archive/schedule/cancel/reschedule; no event on rollback; activity-log and webhook consumers remain Phase 8 |
| Documentation | Done — API, database, security, structure, plan, README/development and `docs/PUBLISHING.md`; menu/settings public routes explicitly deferred |

**Endpoints and permissions**

| Endpoint | Permission |
| --- | --- |
| `POST /api/v1/admin/publishing/entries/{id}/submit` | `content:update` |
| `POST .../{id}/approve` | `content:approve` or `publishing:approve` (+ self-approval rule) |
| `POST .../{id}/reject` | `publishing:approve` |
| `POST .../{id}/publish` | `content:publish` or `publishing:publish` |
| `POST .../{id}/unpublish` | `content:publish` |
| `POST .../{id}/archive` | `content:update` |
| `POST .../{id}/schedule`, `DELETE .../{id}/schedule` | `content:publish` |
| `GET .../review-queue`, `GET .../scheduled` | `publishing:read` |
| `POST .../run-scheduler` | `publishing:manage` |
| `GET /api/v1/admin/locales` | `settings:read` |
| `POST/PATCH/DELETE /api/v1/admin/locales...` | `settings:update` |

Every admin handler has an explicit `@PreAuthorize`; the reflection test discovers the
new controllers, and MockMvc tests cover anonymous 401/403 and insufficient permissions.

**Tests added (18).** `PublishingIT` (11): full lifecycle, every state/action combination,
self-approval, rejection reason persistence, publish idempotency, stable snapshot,
republish, scheduler due/future/cancel/reschedule/failure isolation, two concurrent ticks
publish exactly once, concurrent manual publishes and authorization. `LocaleIT` (3): CRUD,
invalid code/direction/self-fallback/cycle, in-use/default deletion guards, disabled
locale entry rejection and permissions. `PublicDeliveryIT` (3): public isolation and
field allowlist, sanitization with stored JSONB unchanged, ETag/304, pagination/filter
limits, disabled type/archive/unpublish and locale fallback. One V6→V7 case in
`ContentModelMigrationIT`. `HealthControllerIT` was updated only because
`/api/v1/public/**` is now deliberately anonymous; its admin catch-all assertion still
requires 401.

**Migration verification.** `FlywayMigrationIT` reaches V7 from a clean database and
asserts the applied order `1,2,4,5,6,7`. `ContentModelMigrationIT` now upgrades V1+V2/V4/V5
through V7 and adds a V6→V7 case that preserves a published snapshot, status and published
revision while checking the new column, four indexes and locale constraint. No V1–V6 file
was edited. The dev database was not migrated in this phase; migration tests use isolated
schemas and a fresh Testcontainers database.

### 15.1 Known limitations (Phase 7)

1. **Public menus and settings are deferred to Phase 8.** `/api/v1/public/menus/{uid}` and
   `/api/v1/public/settings` are not registered; no fake projection is served.
2. **No persistent activity log or webhooks.** Events are emitted after commit and logged;
   durable audit rows and delivery retries are Phase 8.
3. **No API-client scopes/rate-limit tier on public reads.** All public routes are anonymous;
   bearer client authentication is Phase 8.
4. **No preview of unpublished content.** The public surface never accepts a draft token.
5. **ETag is publication metadata, not a content hash.** Republish changes it; direct SQL
   edits outside the publishing service are unsupported.
6. **Scheduler batch is 100 entries per tick** and relies on PostgreSQL row locks rather
   than a distributed scheduler. Multiple instances are safe for duplicate suppression,
   but there is no Redis/queue lock.

---

## 16. Phase 8 report (2026-12-07)

**Status: complete — awaiting review.** `./mvnw -B verify` → **BUILD SUCCESS**, **284 tests**
(59 unit + 225 Testcontainers integration), 0 failures, 0 errors, 0 skipped.

| Deliverable | Result |
| --- | --- |
| `menu/` | Done — JDBC repository, nested tree mapper, depth 5 / 500-item / cycle / duplicate-id / href / locale / entry-reference validation, full and tree-only PUT, row lock + optional `version` (409 on stale), public delivery with unpublished targets removed |
| `settings/` | Done — singleton typed update with row lock + optional `version`, bounds/timezone/email/locale/preview-template validation, media upload limit read live, public-safe subset with ETag |
| `apiclient/` | Done — `fca_<publicId(12)>_<secret(43)>` tokens, SHA-256 hash-only storage, constant-time compare, one-time token on create/rotate, status/expiry/revocation checks, 60-second `last_used_at` throttle, scope catalog, 7 admin endpoints |
| API-client authentication | Done — `PublicApiFilter` before `CsrfFilter` on `/api/v1/public/**`; path scopes, fail-closed 401/403, never authenticates admin routes, never reads cookies |
| `webhook/` | Done — AES-256-GCM secrets with one-time display, HMAC over exact transmitted bytes, transactional outbox + `SKIP LOCKED` worker, pinned-address SSRF guard, retries 1m/5m/15m/1h (max 5), 100-row/30-day history, test ping, linked redelivery, 9 admin endpoints |
| `activitylog/` | Done — synchronous transactional listener, actor snapshots (user/API client/system), recursive metadata redaction, hashed IP + request id, bounded filters with `createdAt`-only sort, retention job, 2 read-only endpoints (writes → 405) |
| Public delivery | Done — `GET /api/v1/public/menus/{uid}` (locale fallback, ETag, `Content-Language`) and `GET /api/v1/public/settings` (five safe fields, ETag), both anonymous with optional client scope |
| Rate limiting | Done — public per IP (120/min), public per API client (600/min), media upload per user (30/min), bounded map + eviction, `429 RATE_LIMITED` + `Retry-After`; documented per-instance limitation |
| `V8__remaining_modules.sql` | Done — append-only; 6 tables + `settings.version`, composite cross-menu parent FK, checks, delivery claim index, activity indexes; V1–V7 untouched |
| `docs/openapi.json` | Done — generated by `OpenApiIT` from `/v3/api-docs`, every controller path asserted, permissions and security schemes included |
| Documentation | Done — API, database, security, structure, plan, README, development, `.env.example`; new `WEBHOOKS.md`, `ACTIVITY_LOGS.md`, `REDIS_PLAN.md` |

**Endpoints and permissions**

| Endpoint group | Permission |
| --- | --- |
| `GET /api/v1/admin/menus`, `GET /{uid}` | `menus:read` |
| `POST/DELETE /api/v1/admin/menus`, `PUT /{uid}`, `PUT /{uid}/items` | `menus:create` / `menus:delete` / `menus:update` |
| `GET/PUT /api/v1/admin/settings` | `settings:read` / `settings:update` |
| `GET /api/v1/admin/api-clients`, `/{id}`, `/{id}/scopes` | `api-management:read` |
| `POST/PATCH/DELETE /api/v1/admin/api-clients` | `api-management:create` / `:update` / `:delete` |
| `POST /api/v1/admin/api-clients/{id}/rotate` | `api-management:manage` |
| `GET /api/v1/admin/webhooks`, `/{id}`, `/{id}/deliveries` | `webhooks:read` |
| `POST/PATCH/DELETE /api/v1/admin/webhooks` | `webhooks:create` / `:update` / `:delete` |
| `POST /{id}/rotate-secret`, `POST /{id}/test`, `POST /deliveries/{id}/redeliver` | `webhooks:manage` |
| `GET /api/v1/admin/activity-logs`, `/{id}` | `activity-logs:read` |
| `GET /api/v1/public/menus/{uid}`, `GET /api/v1/public/settings` | anonymous (optional `menus:read` / `settings:read` client) |

Every new admin handler has an explicit `@PreAuthorize`, appears in the exported document and
has 401/403 coverage. Public routes are explicitly anonymous in `SecurityConfig`.

**Tests added (38 integration).** `MenuIT` (8): CRUD/round-trip, depth 5 accepted and 6
rejected, duplicate ids, unsafe hrefs, unknown locale, cross-menu parent via SQL, stale
version, tree-only metadata preservation, public filtering, permissions. `SettingsIT` (5):
shape, every bound, invalid timezone/email/locale, optimistic lock, public allowlist.
`ApiClientIT` (7): token format/hash-only storage, one-time display, revoked/inactive/expired
rejection, scope enforcement, admin-route rejection, rotation invalidation, throttled
last-used, CSRF behaviour. `WebhookIT` (8): one-time secret, exact-byte HMAC, 3xx/non-2xx/
timeout failures, retry schedule and exhaustion, durable claim (one send), ping, redelivery,
SSRF/HTTP rejection, response cap. `ActivityLogIT` (6): failed-login redaction, actor
snapshot, recursive redaction, filters/sort/size, retention, no write routes. `RateLimitIT`
(2): public IP bucket with admin immunity, media bucket. `OpenApiIT` (1): parse, path
coverage, security schemes, no secrets. Migration: `ContentModelMigrationIT` adds V7→V8 with
settings preservation and new tables/indexes; `FlywayMigrationIT` seed assertions moved to a
fresh isolated schema. Unit: `SsrfGuardTest`, `WebhookCryptoTest`, `WebhookSignatureTest`,
`ApiClientTokensTest`, `MetadataRedactorTest` (+19, total 59).

**Deviations (documented)**

1. `activity_logs.entity_id` is `varchar(64)` (not `uuid`) so locale codes and other
   non-UUID identifiers can be recorded.
2. Phase 4–7 list endpoints keep their fixed 25-row default; `settings.pageSize` governs the
   new Phase 8 endpoints. Existing contracts were not changed.
3. Webhook payloads are stored as `jsonb`; PostgreSQL normalizes key order/spacing. The
   worker signs and sends the exact bytes read back, so verifiers always match.
4. `content:preview` remains catalog-only: no public route consumes it and unpublished
   content is never exposed.
5. Rate limits are in-memory and per application instance; see `docs/REDIS_PLAN.md`.
6. API-client authentication lives in `security` behind an interface implemented by
   `apiclient`, avoiding a `security → apiclient` package cycle.

**Not verified / deferred**

- No Redis and no distributed rate limiting (explicitly deferred).
- Webhook tests use a local HTTPS server; no real internet endpoint is called.
- The frontend was not modified; Phase 9 integration remains out of scope.

---

## 17. Phase 10 report (2026-12-08)

**Status:** complete for the backend; frontend integration deferred.

- `JAVA_HOME=<jdk-21> ./mvnw -B clean verify`: **BUILD SUCCESS**, 61 unit + 226
  integration tests, 0 failures, 0 errors, 0 skipped (PostgreSQL 16 Testcontainers).
- Migrations: fresh V8, V7→V8 and earlier supported upgrade paths pass; restart on V8
  executes no migration; checksums validate. V1–V8 were not edited.
- Fixed defects: public API token/scope validation was coupled to rate limiting;
  webhook test/redelivery could return another concurrent delivery row; wildcard CORS was
  accepted until request time; public menu assembly had one published-status query per
  item. Regression coverage: `PublicApiAuthenticationIT`, `WebhookIT`,
  `CorsPropertiesTest`, `MenuIT`.
- New documentation: `docs/README.md` (operations/deployment) and
  `docs/PHASE_10_FINAL_AUDIT.md` (full report). Existing security, database, publishing,
  structure, media and webhook docs were corrected to match implementation.
- `docs/openapi.json` regenerated by `OpenApiIT`; no Phase 10 API contract change.
- Not tested: Nginx `nginx -t` (Nginx unavailable), production Compose (none tracked),
  production infrastructure deployment, browser/frontend integration.

**Final verification:** 63 unit + 226 integration tests, 0 failures/errors/skips, after
adding direct rich-text sanitizer coverage.
