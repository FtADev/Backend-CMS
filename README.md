# Forma CMS — Backend

Schema-driven content management backend for the Forma CMS admin (Next.js) and its
public delivery API. It models content types, entries, media, publishing, menus,
localization, users, roles and permissions, and exposes two surfaces:

- `/api/v1/admin/**` — authenticated, permission-gated administration.
- `/api/v1/public/**` — anonymous read-only delivery of published snapshots.

Backend Phases 1–8 are implemented: foundation, authentication/authorization,
users/roles, content types/components, entries, media, publishing/localization with
anonymous public delivery, menus, settings, API clients, webhooks and activity logs.
Phase 10 completed the final backend audit; the audit report is
[docs/PHASE_10_FINAL_AUDIT.md](docs/PHASE_10_FINAL_AUDIT.md). The frontend Phase 9
integration remains a separate repository and its live walkthrough is deferred.

---

## Technology stack

| Layer | Choice |
| --- | --- |
| Language / runtime | Java 21 |
| Framework | Spring Boot 3.5.16 (Spring Framework 6.2, Spring Security 6.5) |
| Persistence | Spring Data JPA / Hibernate 6.6, PostgreSQL 16 |
| Schema | Flyway (append-only migrations); Hibernate `ddl-auto: validate` |
| Security | Cookie JWT (HS256), BCrypt(12), CSRF double-submit + Origin check, method security |
| API docs | springdoc-openapi / Swagger UI |
| Tests | JUnit 5, MockMvc, Testcontainers PostgreSQL 16 |
| Local dependencies | Docker Compose: PostgreSQL 16 and pgAdmin 4 (development only) |

## Prerequisites

- **JDK 21** — `JAVA_HOME` must point at it. The Maven wrapper (`./mvnw`) uses it.
- **Docker Desktop** — needed for the local database and for integration tests (no H2
  fallback; the suite fails rather than skipping).
- **Maven** — not required on `PATH`; `./mvnw` downloads Maven 3.9.11.

On Windows, run the commands from Git Bash. `java` on `PATH` may still be Java 8; the
wrapper honours `JAVA_HOME`, so always use `./mvnw`.

---

## Architecture and modules

One deployable Spring Boot application, organised by feature under `com.cms`:

| Package | Responsibility |
| --- | --- |
| `common` | Response envelopes (`ApiResponse`, `PageResponse`, `ApiError`), error codes, global exception handler, request ids, pagination helper |
| `config` | Jackson, CORS, OpenAPI |
| `security` | Stateless filter chain, JWT issue/parse, cookie factory, CSRF/Origin filter, rate limiting, `CurrentUser` and effective authorities |
| `auth` | Login, refresh rotation and reuse detection, password change/reset, bootstrap admin |
| `user` | Users, accounts, admin CRUD, activation/deactivation, session revocation |
| `role` | Role CRUD, permission replacement, deletion guards |
| `permission` | Catalog read API and role → permission grant persistence |
| `contenttype`, `component` | Content-type and component definitions, schema versions and validation |
| `entry` | Entries (JSONB), relations, media references, immutable revisions |
| `media` | Filesystem storage, metadata, usage guards, public/private streaming |
| `publishing` | Review state machine, snapshots, scheduling and lifecycle events |
| `delivery` | Anonymous read-only public projections from published snapshots |
| `locale` | Locale CRUD, enable/disable, fallback-chain validation |
| `menu` | Localized menus and validated nested item trees |
| `settings` | Singleton workspace settings with optimistic locking |
| `apiclient` | Scoped bearer clients, hash-only token storage, last-used tracking |
| `webhook` | Endpoints, AES-GCM secrets, signed durable delivery, retries, SSRF guard |
| `activitylog` | Append-only audit trail with redaction and retention |

Rules that hold across modules:

- A module owns its repository; other modules call its service.
- Authorization is data-driven: permissions are read from `roles → role_permissions`
  on every request, so a grant change applies without re-login.
- Every `/api/v1/admin` handler has an explicit `@PreAuthorize`, enforced by a
  reflection test.
- Migrations are append-only. An applied migration is never edited.

Detailed design: [PROJECT_STRUCTURE.md](docs/PROJECT_STRUCTURE.md). Operations and
deployment: [docs/README.md](docs/README.md).

---

## Configuration

Copy the template and adjust it locally. `.env` is git-ignored and must never be
committed.

```bash
cp .env.example .env
```

Docker Compose reads `.env` automatically. The Spring application reads real environment
variables (IDE run configuration, shell export, or your deployment platform) — it does
**not** read `.env` itself. Export the values or place them in your run configuration.

| Variable | Required | Purpose |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | yes | `dev`, `test` or `prod`. No default on purpose. |
| `CMS_DB_URL` | prod | JDBC URL; dev defaults to `jdbc:postgresql://localhost:5433/cms` |
| `CMS_DB_POOL_SIZE` / `CMS_DB_MIN_IDLE` | no | Production Hikari pool bounds (defaults `20` / `5`) |
| `CMS_DB_USERNAME` / `CMS_DB_PASSWORD` | prod | Database credentials; dev defaults are local-only |
| `CMS_DB_PORT` | no | Host port Compose publishes (default `5433`) |
| `CMS_JWT_SECRET` | prod | HS256 signing key, at least 32 bytes. Dev/test use an explicitly insecure value; prod has none. |
| `CMS_CORS_ALLOWED_ORIGINS` | prod | Comma-separated exact origins (`http://localhost:3000` in dev) |
| `CMS_MAX_ENTRY_BYTES` | no | Maximum JSON size of one entry's `data` (default `1MB` = 1 MiB = `1048576` bytes); oversized writes answer `413 ENTRY_TOO_LARGE` |
| `MEDIA_ROOT` | prod recommended | Absolute media directory outside the repository (bucket root; public/private subtrees are created) |
| `CMS_MEDIA_PUBLIC_BASE_URL` | no | Public media base for response URLs (default `/media`) |
| `CMS_MEDIA_MAX_UPLOAD_MB` | no | Fallback upload limit if `settings.max_upload_mb` cannot be read (default `25`) |
| `CMS_MEDIA_CLEANUP_ENABLED` | no | Enable scheduled staging/orphan cleanup (default `true`) |
| `CMS_MEDIA_STAGING_RETENTION` / `CMS_MEDIA_ORPHAN_RETENTION` | no | Cleanup age thresholds (defaults `PT24H` / `P7D`) |
| `CMS_MULTIPART_MAX_FILE_SIZE` / `CMS_MULTIPART_MAX_REQUEST_SIZE` | no | Servlet outer limits (defaults `25MB` / `26MB`) |
| `CMS_WEBHOOK_ENC_KEY` | prod | Base64 32-byte AES-256-GCM key used to encrypt webhook signing secrets. Production startup fails without it. |
| `CMS_WEBHOOK_WORKER_ENABLED` / `CMS_WEBHOOK_WORKER_INTERVAL_MS` | no | Durable webhook delivery worker (defaults `true` / `5000`) |
| `CMS_WEBHOOK_ALLOWED_HOSTS` | no | Optional comma-separated webhook destination allowlist |
| `CMS_WEBHOOK_CLAIM_BATCH` / `CMS_WEBHOOK_CLAIM_LEASE` | no | Worker claim batch and lease (defaults `20` / `PT2M`) |
| `CMS_WEBHOOK_HISTORY_LIMIT` / `CMS_WEBHOOK_RETENTION` | no | Delivery history cap and retention (defaults `100` / `P30D`) |
| `CMS_RATE_LIMIT_PUBLIC_PER_IP` / `CMS_RATE_LIMIT_PUBLIC_PER_CLIENT` | no | Public API limits per minute (defaults `120` / `600`) |
| `CMS_RATE_LIMIT_MEDIA_PER_USER` | no | Media uploads per minute per user (default `30`) |
| `CMS_ACTIVITY_RETENTION_DAYS` | no | Activity-log retention in days (default `365`) |
| `CMS_PUBLISHING_SCHEDULER_ENABLED` | no | Enable the in-process publication scheduler (default `true`) |
| `CMS_PUBLISHING_SCHEDULER_INTERVAL_MS` / `CMS_PUBLISHING_SCHEDULER_INITIAL_DELAY_MS` | no | Fixed delay and initial delay in ms (defaults `30000` / `5000`) |
| `CMS_BOOTSTRAP_ADMIN_EMAIL` / `CMS_BOOTSTRAP_ADMIN_PASSWORD` | first run | Creates the first super-admin while `users` is empty |
| `CMS_LOG_FILE` | no | Production log file path (default `logs/cms-backend.log`) |
| `PGADMIN_DEFAULT_EMAIL` / `PGADMIN_DEFAULT_PASSWORD` | no | Development pgAdmin login |
| `PGADMIN_PORT` | no | Host port for pgAdmin (default `5050`) |

Production configuration contains no development credentials; missing required values
fail startup rather than falling back.

### Media storage

Media metadata is in PostgreSQL; bytes are under `MEDIA_ROOT` in separate `public/` and
`private/yyyy/MM/` trees. Uploads default to Private and private bytes are available only
through the authenticated content endpoint. Public files are served from
`MEDIA_ROOT/public`; the Nginx reference is `deploy/nginx/forma.conf`. See
[docs/MEDIA.md](docs/MEDIA.md) for Windows/Linux paths, permissions, supported types,
backup, cleanup and recovery. Do not commit `.data/media`, uploaded test files or logs.

---

## Start PostgreSQL (and pgAdmin)

```bash
docker compose -f docker-compose.dev.yml up -d
docker compose -f docker-compose.dev.yml ps        # both services should report healthy
```

- PostgreSQL 16 is published on `localhost:5433` (this workstation already uses 5432).
  The schema is created by Flyway on application startup.
- pgAdmin 4 is published on `127.0.0.1:5050` only. It is not part of any production
  deployment.

Stop the stack without deleting data:

```bash
docker compose -f docker-compose.dev.yml down
```

The named volumes `forma-cms-postgres-data` and `forma-cms-pgadmin-data` persist the
database and the pgAdmin configuration. `docker compose ... down -v` deletes them — do
not run it unless you intend to lose the local database.

---

## Run the application locally

```bash
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run
```

Flyway applies pending migrations, Hibernate validates the schema, and the app listens on
`http://localhost:8080`. To create the first administrator, set
`CMS_BOOTSTRAP_ADMIN_EMAIL` and `CMS_BOOTSTRAP_ADMIN_PASSWORD` before that first start
(the initializer only runs while `users` is empty).

Health checks:

```bash
curl http://localhost:8080/actuator/health        # public, minimal
```

The admin health endpoint requires an authenticated session with `settings:read`.

The publication scheduler is enabled by default and runs every 30 seconds. It uses
PostgreSQL row locks, so two ticks cannot publish one entry twice. Tests and single-shot
operations can disable it with `CMS_PUBLISHING_SCHEDULER_ENABLED=false` and call the
manual `POST /api/v1/admin/publishing/run-scheduler` endpoint instead.

---

## Connecting the Next.js frontend

The admin frontend is a separate Next.js application. It talks to this backend in two
ways: directly to `http://localhost:8080` in development, and through the frontend
origin in production. These rules must hold:

- **CORS origin must match exactly.** `CMS_CORS_ALLOWED_ORIGINS` takes a
  comma-separated list of exact origins: scheme, host and port, with no trailing slash
  and no `*`. The value must equal the `Origin` header the browser sends. For local
  development that is
  `CMS_CORS_ALLOWED_ORIGINS=http://localhost:3000`; for production, for example,
  `CMS_CORS_ALLOWED_ORIGINS=https://admin.example.com`. A frontend served on
  `http://127.0.0.1:3000` is a different origin from `http://localhost:3000`, and
  `https://admin.example.com:8443` is different from `https://admin.example.com`.
  Browsers send `Origin` on cross-origin requests and on every non-GET request, so a
  missing or different origin is rejected before the request reaches a controller.
- **Cookies are `HttpOnly`.** Login sets `forma_at` (path `/`) and `forma_rt` (path
  `/api/v1/auth`). JavaScript cannot read them. Both are `HttpOnly` and `SameSite=Lax`,
  and `Secure` in production (`cms.security.cookie.secure=true` in `application-prod.yml`).
  Send `credentials: 'include'` on every `fetch`; `mode: 'cors'` alone does not send
  cookies. A cross-site deployment (frontend and API on different sites) would also
  need `SameSite=None; Secure`, which the current cookie settings do not produce.
- **CSRF double-submit.** Call `GET /api/v1/auth/csrf` first. The response body returns
  `token` and `headerName`, and the `XSRF-TOKEN` cookie is written (this cookie is
  readable by JavaScript on purpose). Send that token in the `X-XSRF-TOKEN` header on
  every non-GET request: `POST`, `PUT`, `PATCH` and `DELETE`. Login, refresh, forgot
  password and reset password are exempt from the token check, but they still require a
  permitted `Origin`. A missing or stale token answers `403 CSRF_TOKEN_INVALID`.
- **Unknown JSON properties are rejected.** Jackson runs with
  `fail-on-unknown-properties: true`, so an extra property in a request body answers
  `400 MALFORMED_REQUEST` instead of being ignored. Frontend TypeScript types must not
  send fields the API does not define.
- **Lists are 1-based and bounded.** Query parameters `page` (1-based) and `size`
  (1 to 100, default 25) control every list endpoint; responses carry `meta.page`,
  `meta.size`, `meta.totalElements`, `meta.totalPages`, `meta.hasNext` and
  `meta.hasPrevious`. `page=0` or `size=101` answers `400 VALIDATION_FAILED`.
- **Proxy `/api/v1/*` through the frontend origin in production.** Serve the API on the
  same origin as the admin (for example Next.js rewrites or Nginx in front of both).
  Cookies then stay same-origin and `SameSite=Lax` works, no CORS preflight is needed,
  and the `Origin` the browser sends is the frontend origin you configured.

The full contract, including error codes and envelopes, is in
[docs/API_DESIGN.md](docs/API_DESIGN.md). The cookie and CSRF design is in
[docs/SECURITY.md](docs/SECURITY.md).

---

## Tests

```bash
./mvnw test        # unit tests only
./mvnw verify      # unit + integration tests (Testcontainers PostgreSQL 16)
```

Integration tests (`*IT`) start one `postgres:16-alpine` container per JVM and share it
across classes; Docker must be running. Tests never skip because Docker is missing.

---

## URLs and database access

| URL | Purpose |
| --- | --- |
| `http://localhost:8080/swagger-ui.html` | Swagger UI |
| `http://localhost:8080/v3/api-docs` | OpenAPI 3 document |
| `http://localhost:8080/api/v1/admin/health` | App + database status (`settings:read`) |
| `http://localhost:8080/api/v1/public/content-types` | Anonymous public content-type catalog |
| `http://localhost:8080/api/v1/public/{apiId}` | Anonymous published collection/document list |
| `http://localhost:8080/api/v1/public/locales` | Anonymous enabled locales |
| `http://localhost:8080/api/v1/public/menus/{uid}` | Anonymous localized menu delivery |
| `http://localhost:8080/api/v1/public/settings` | Anonymous public settings subset |
| `http://localhost:8080/api/v1/admin/activity-logs` | Audit trail (`activity-logs:read`) |
| `http://localhost:8080/api/v1/admin/webhooks` | Webhook endpoints (`webhooks:*`) |
| `http://localhost:8080/actuator/health` | Public liveness/readiness |
| `http://localhost:5050` | pgAdmin 4 (development only) |

Local database connection:

| Setting | Value |
| --- | --- |
| Host (from the host machine) | `localhost` |
| Port (host) | `5433` |
| Database | `cms` |
| User | `cms` |
| Password | `CMS_DB_PASSWORD` (default `cms_dev_password` in Compose) |
| URL | `jdbc:postgresql://localhost:5433/cms` |

Shell access:

```bash
docker exec -it forma-cms-postgres psql -U cms -d cms
```

### pgAdmin 4

1. Open <http://localhost:5050> and log in with `PGADMIN_DEFAULT_EMAIL` /
   `PGADMIN_DEFAULT_PASSWORD` (defaults: `admin@example.com` / `pgadmin_dev_password`).
2. **Register the server**: right-click *Servers* → *Register* → *Server…*.
3. On the **General** tab set a display name, e.g. `Forma CMS (dev)`.
4. On the **Connection** tab use:
   - Host: `postgres` — the Compose service name, because pgAdmin talks to PostgreSQL
     inside the Compose network.
   - Port: `5432` — the internal container port, **not** the host-mapped `5433`.
   - Maintenance database: `cms`
   - Username: `cms`
   - Password: the value of `CMS_DB_PASSWORD` (default `cms_dev_password`).
5. Save, expand `Forma CMS (dev)` → *Databases* → `cms` → *Schemas* → `public` →
   *Tables* to browse `users`, `roles`, `permissions`, `role_permissions`,
   `refresh_tokens` and `password_reset_tokens`.

The GUI is loopback-only. Do not add it to production Compose files or expose port 5050
publicly.

---

## Documentation

| Document | Contents |
| --- | --- |
| [docs/PROJECT_STRUCTURE.md](docs/PROJECT_STRUCTURE.md) | Architecture, module boundaries, frontend mapping |
| [docs/SECURITY.md](docs/SECURITY.md) | Authentication, authorization, CSRF/CORS, threat model |
| [docs/API_DESIGN.md](docs/API_DESIGN.md) | Endpoint contracts, envelopes, error codes |
| [docs/DATABASE.md](docs/DATABASE.md) | Schema, migrations, indexing rules |
| [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) | Local setup, profiles, curl walkthrough, troubleshooting |
| [docs/IMPLEMENTATION_PLAN.md](docs/IMPLEMENTATION_PLAN.md) | Phase plan, gates and phase reports |
| [docs/WEBHOOKS.md](docs/WEBHOOKS.md) | Signing, retries, SSRF defense and troubleshooting |
| [docs/ACTIVITY_LOGS.md](docs/ACTIVITY_LOGS.md) | Audit coverage, redaction, retention, actors |
| [docs/REDIS_PLAN.md](docs/REDIS_PLAN.md) | Deferred Redis integration points |
| [docs/openapi.json](docs/openapi.json) | Generated OpenAPI 3 document (all endpoints) |

## Known limitations

- No SMTP in v1: password-reset (and account-activation) tokens are surfaced only in the
  development log and, when `cms.security.reset.expose-token=true`, in admin responses.
  Production must create users with a password.
- Login lockout and rate limiting are in-memory and **per application instance** until the
  Redis phase; see [docs/REDIS_PLAN.md](docs/REDIS_PLAN.md). API-client and media-upload
  buckets have the same limitation.
- `content:preview` is in the API-client scope catalog but no public route consumes it;
  previewing unpublished content remains an admin-authenticated future capability.
- Webhook delivery history is capped (100 per endpoint / 30 days); it is not a permanent
  event archive. Response bodies are never stored.
- The activity log is append-only by application design (no update/delete API); database
  superusers can still modify rows.
- This repository holds the backend only; the Next.js frontend is integrated in Phase 9.
