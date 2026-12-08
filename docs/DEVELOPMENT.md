# Forma CMS — Development Guide

Operational instructions for running the backend locally. Architectural rules live in
[PROJECT_STRUCTURE.md](PROJECT_STRUCTURE.md); configuration rules in
[SECURITY.md](SECURITY.md); schema rules in [DATABASE.md](DATABASE.md).

---

## 1. Prerequisites

| Tool | Version | Notes |
| --- | --- | --- |
| JDK | 21 | `JAVA_HOME` must point at it; `./mvnw` honours it. On this host `java` on `PATH` is 1.8, so always use the wrapper. |
| Maven | via `./mvnw` | Wrapper resolves Maven 3.9.11; no system install needed (`3.10.x` breaks IntelliJ's Maven importer, see §2.1). |
| Docker Desktop | running | Required for `docker-compose.dev.yml` and for Testcontainers integration tests. |
| PostgreSQL | 16 (`postgres:16-alpine`) | Supplied by Compose locally and by Testcontainers in tests. |
| pgAdmin 4 | Compose service, optional | Development GUI at <http://localhost:5050>; loopback only, never deployed (see the root `README.md`). |

There is **no H2 fallback**: integration tests fail if Docker is unavailable rather than
silently passing on a different database.

---

## 2. First run

```bash
# 1. Start PostgreSQL 16
cp .env.example .env        # adjust values if needed; .env is git-ignored
docker compose -f docker-compose.dev.yml up -d
docker compose -f docker-compose.dev.yml ps      # wait for "healthy"

# 2. Build, migrate and test
./mvnw verify               # unit tests + Testcontainers integration tests

# 3. Run the application
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run
```

### 2.1 Running from IntelliJ IDEA

Use the shared run configuration **CMS Backend (dev)** (`.run/CMS Backend (dev).run.xml`).
It activates the `dev` profile; starting `CmsApplication` without a profile fails with
`Failed to configure a DataSource: 'url' attribute is not specified`, because the base
`application.yml` has no datasource and no default profile.

If you create your own Spring Boot run configuration instead, set
**Active profiles** = `dev` (or add `SPRING_PROFILES_ACTIVE=dev` as an environment
variable) and keep **Maven home** = `Bundled (Maven 3)`: the wrapper is pinned to Maven
3.9.11 because IntelliJ's embedded Maven cannot load 3.10.x (IDEA-391550).

Flyway applies `src/main/resources/db/migration/*.sql` at startup and Hibernate runs
with `ddl-auto: validate`. The schema is never generated from entities.

---

## 3. Profiles

| Profile | Datasource | SQL logging | CORS | Use |
| --- | --- | --- | --- | --- |
| `dev` | `localhost:5433/cms` with dev defaults | DEBUG | `http://localhost:3000` by default | Local development |
| `test` | Testcontainers PostgreSQL 16 | off | test origin | `./mvnw verify` |
| `prod` | required env vars, no defaults | off | required env var, no default | Deployment |

`application.yml` deliberately defines no default profile. A process started without
`SPRING_PROFILES_ACTIVE` has no datasource and fails fast.

Production requires at least:

```
SPRING_PROFILES_ACTIVE=prod
CMS_DB_URL=jdbc:postgresql://host:5432/cms
CMS_DB_USERNAME=...
CMS_DB_PASSWORD=...
CMS_CORS_ALLOWED_ORIGINS=https://cms.example.com
MEDIA_ROOT=/var/cms/media
```

Secrets are never committed; `.env` is ignored and only `.env.example` is tracked.

---

## 4. Endpoints

| URL | Auth | Purpose |
| --- | --- | --- |
| `http://localhost:8080/swagger-ui.html` | public | Swagger UI |
| `http://localhost:8080/v3/api-docs` | public | OpenAPI 3 document |
| `http://localhost:8080/api/v1/auth/login` | public | Email + password login (sets cookies) |
| `http://localhost:8080/api/v1/auth/csrf` | public | Issues the `XSRF-TOKEN` cookie |
| `http://localhost:8080/api/v1/auth/me` | access cookie | Identity, role and effective permissions |
| `http://localhost:8080/api/v1/admin/health` | `settings:read` | Application + database status |
| `http://localhost:8080/api/v1/admin/users` | `users:*` | User administration, activation and session revocation |
| `http://localhost:8080/api/v1/admin/roles` | `roles:*` | Role CRUD and permission replacement |
| `http://localhost:8080/api/v1/admin/permissions` | `roles:read` | Assignable permission catalog |
| `http://localhost:8080/api/v1/admin/publishing/review-queue` | `publishing:read` | Entries awaiting review |
| `http://localhost:8080/api/v1/admin/locales` | `settings:read` | Locale configuration |
| `http://localhost:8080/api/v1/public/content-types` | public | Public content types and fields |
| `http://localhost:8080/api/v1/public/locales` | public | Enabled locales |
| `http://localhost:8080/api/v1/public/menus/{uid}` | public (optional `menus:read` client) | Localized menu, unpublished targets removed |
| `http://localhost:8080/api/v1/public/settings` | public (optional `settings:read` client) | Public settings subset |
| `http://localhost:8080/api/v1/admin/menus` | `menus:*` | Menus and nested item trees |
| `http://localhost:8080/api/v1/admin/settings` | `settings:read` / `settings:update` | Workspace settings |
| `http://localhost:8080/api/v1/admin/api-clients` | `api-management:*` | Scoped bearer clients (token shown once) |
| `http://localhost:8080/api/v1/admin/webhooks` | `webhooks:*` | Webhook endpoints and delivery history |
| `http://localhost:8080/api/v1/admin/activity-logs` | `activity-logs:read` | Append-only audit trail |
| `http://localhost:8080/actuator/health` | public | Minimal liveness/readiness |

Everything else is authenticated by default; `@PreAuthorize` adds the permission gate.
Every response carries `X-Request-ID`; error responses repeat it as `error.traceId`.

### 4.1 Creating the first administrator

There is no seeded user. Set both variables before the first start:

```bash
CMS_BOOTSTRAP_ADMIN_EMAIL=you@example.com \
CMS_BOOTSTRAP_ADMIN_PASSWORD='a-password-of-12-plus-characters' \
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run
```

The initializer only runs while the users table is empty, stores a BCrypt(12) hash,
assigns `super-admin`, and never logs the password. Omitting either variable skips
creation. The password must satisfy the policy (12+ characters, not common, not the
email).

### 4.2 Trying authentication with curl

```bash
# 1. Log in; cookies land in cookies.txt (forma_at on /, forma_rt on /api/v1/auth)
curl -s -c cookies.txt -X POST http://localhost:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -H 'Origin: http://localhost:3000' \
  -d '{"email":"you@example.com","password":"a-password-of-12-plus-characters"}'

# 2. Bootstrap the CSRF token (cookie + body token)
curl -s -b cookies.txt -c cookies.txt http://localhost:8080/api/v1/auth/csrf

# 3. Read the current user
curl -s -b cookies.txt http://localhost:8080/api/v1/auth/me
```

Cookie-authenticated writes need both the `XSRF-TOKEN` cookie and the matching
`X-XSRF-TOKEN` header, and an `Origin` from `CMS_CORS_ALLOWED_ORIGINS`.

---

## 5. Tests

```bash
./mvnw test        # unit tests only (*Test)
./mvnw verify      # unit + integration tests (*IT), Testcontainers PostgreSQL 16
```

Integration tests share one PostgreSQL container per JVM and start it in a static
initializer. If Docker is not running the suite fails; it is never skipped.

The test profile disables the automatic publication scheduler (`cms.publishing.scheduler-enabled=false`)
so fixtures do not race background ticks. Scheduler tests call the scheduler bean
directly. For local debugging, the scheduler can be disabled with
`CMS_PUBLISHING_SCHEDULER_ENABLED=false` and invoked through
`POST /api/v1/admin/publishing/run-scheduler` (`publishing:manage`).

The test profile also disables the webhook worker (`cms.webhooks.worker-enabled=false`),
supplies a fixed `CMS_WEBHOOK_ENC_KEY`, and enables `trust-all-tls` plus
`allow-private-targets` so webhook tests can use a local HTTPS server; `WebhookCrypto`
refuses those two flags under `prod`. Tests never call a real internet endpoint.

`OpenApiIT` reads the running application's `/v3/api-docs`, asserts every controller path is
present, and rewrites `docs/openapi.json`. Regenerate it with
`./mvnw -B verify -Dit.test=OpenApiIT`; do not hand-edit the file.

Phase 8 suites: `MenuIT`, `SettingsIT`, `ApiClientIT`, `WebhookIT`, `ActivityLogIT`,
`RateLimitIT` (dedicated small limits via `@TestPropertySource`), `OpenApiIT`, plus
migration cases in `FlywayMigrationIT` and `ContentModelMigrationIT`.

---

## 6. Database access

```bash
docker exec -it forma-cms-postgres psql -U cms -d cms
```

For a GUI, open <http://localhost:5050> (pgAdmin 4 from `docker-compose.dev.yml`) and
register a server with host `postgres`, port `5432`, database `cms`, user `cms` and the
value of `CMS_DB_PASSWORD`. Use the Compose service name and internal port, not the
host-mapped `localhost:5433`. Credentials come from `PGADMIN_DEFAULT_EMAIL` /
`PGADMIN_DEFAULT_PASSWORD`. The full walkthrough is in the root `README.md`.

Useful checks:

```sql
select version, description, success from flyway_schema_history;
select code from roles order by code;
select count(*) from permissions;
```

---

## 7. Troubleshooting

| Symptom | Cause | Fix |
| --- | --- | --- |
| `UnsupportedClassVersionError` | Maven used Java 8 from `PATH` | Ensure `JAVA_HOME` points to JDK 21; use `./mvnw`. |
| `Flyway ... validate failed` | An applied migration was edited | Never edit applied migrations; add a new one. Restore the original checksum if edited locally. |
| Integration tests fail connecting to Docker | Docker Desktop not running | Start Docker Desktop and re-run `./mvnw verify`. |
| `Schema validation: missing table` | `ddl-auto` changed or migration not applied | Keep `validate`, run the application once to apply Flyway. |
| Port 5433 already in use | Another PostgreSQL is running | Set `CMS_DB_PORT=5434` and `CMS_DB_URL` accordingly. |
| `password authentication failed for user "cms"` | The app reached a different PostgreSQL (this host runs a native service on 5432) | Use the Compose port: `CMS_DB_URL=jdbc:postgresql://localhost:5433/cms`. |
| pgAdmin cannot connect to `postgres:5432` | The server was registered with `localhost` or port `5433` | Inside Compose the host is the service name `postgres` and the port is `5432`. |
