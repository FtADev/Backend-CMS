# Forma CMS backend — operations guide

This is the backend-only run, configuration and deployment guide. The Next.js admin is
in a separate repository and is not deployed by this project.

## 1. What runs

| Process | Purpose |
| --- | --- |
| Spring Boot application | Admin API (`/api/v1/admin/**`), public delivery (`/api/v1/public/**`), authentication, media streaming, schedulers and webhook worker |
| PostgreSQL 16 | Authoritative data store; schema owned by Flyway |
| Nginx (recommended) | TLS termination, reverse proxy to the application and public media files |
| Filesystem (`MEDIA_ROOT`) | Media bytes, split into `public/`, `private/` and `.staging/` |

The application is stateless apart from its database, media volume and in-memory rate
limiters. It can be restarted at any time; a restart does not rerun applied Flyway
migrations.

## 2. Local development

### Prerequisites

- JDK 21 with `JAVA_HOME` pointing at it
- Docker Desktop (PostgreSQL and Testcontainers)
- Git Bash on Windows for the documented commands

### Start and run

```bash
cd CMS-Backend
cp .env.example .env
docker compose -f docker-compose.dev.yml up -d
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run
```

The API listens on `http://localhost:8080`; PostgreSQL is published on `localhost:5433`.
The first administrator is created only while `users` is empty, from
`CMS_BOOTSTRAP_ADMIN_EMAIL` and `CMS_BOOTSTRAP_ADMIN_PASSWORD` (minimum 12 characters).

### Tests

```bash
./mvnw test       # unit tests
./mvnw verify     # unit + PostgreSQL/Testcontainers integration tests
```

Integration tests fail when Docker is unavailable; they never fall back to H2 or skip
silently. The suite shares one PostgreSQL 16 container per JVM.

## 3. Configuration

The base `application.yml` has no active profile and the production profile has no
unsafe fallback for required values.

### Required in production

| Variable | Requirement |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | `prod` |
| `CMS_DB_URL` | JDBC PostgreSQL URL, e.g. `jdbc:postgresql://db:5432/cms` |
| `CMS_DB_USERNAME` / `CMS_DB_PASSWORD` | Database credentials |
| `CMS_JWT_SECRET` | At least 32 bytes; startup fails if missing or short |
| `CMS_CORS_ALLOWED_ORIGINS` | Exact comma-separated frontend origins; no wildcard |
| `MEDIA_ROOT` | Absolute writable directory outside the deployment bundle |
| `CMS_WEBHOOK_ENC_KEY` | Base64 of exactly 32 random bytes; startup fails without it |

### Common optional values

| Variable | Default | Notes |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | HTTP listener |
| `CMS_DB_POOL_SIZE` / `CMS_DB_MIN_IDLE` | `20` / `5` | Hikari pool |
| `CMS_LOG_FILE` | `logs/cms-backend.log` | Production log file |
| `CMS_MEDIA_MAX_UPLOAD_MB` | `25` | Fallback when the settings row is unavailable |
| `CMS_MEDIA_PUBLIC_BASE_URL` | `/media` | Prefix returned in public media URLs |
| `CMS_MEDIA_CLEANUP_ENABLED` | `true` | Scheduled staging/orphan cleanup |
| `CMS_MEDIA_STAGING_RETENTION` / `CMS_MEDIA_ORPHAN_RETENTION` | `PT24H` / `P7D` | Cleanup thresholds |
| `CMS_MULTIPART_MAX_FILE_SIZE` / `CMS_MULTIPART_MAX_REQUEST_SIZE` | `25MB` / `26MB` | Servlet outer limits |
| `CMS_MAX_ENTRY_BYTES` | `1MB` (`1048576`) | Maximum entry JSON size |
| `CMS_PUBLISHING_SCHEDULER_ENABLED` | `true` | In-process scheduler |
| `CMS_WEBHOOK_WORKER_ENABLED` | `true` | Durable webhook worker |
| `CMS_WEBHOOK_ALLOWED_HOSTS` | empty | Optional destination allowlist |
| `CMS_WEBHOOK_CLAIM_BATCH` / `CMS_WEBHOOK_CLAIM_LEASE` | `20` / `PT2M` | Worker claim settings |
| `CMS_WEBHOOK_HISTORY_LIMIT` / `CMS_WEBHOOK_RETENTION` | `100` / `P30D` | Delivery history retention |
| `CMS_RATE_LIMIT_ENABLED` | `true` | In-memory, per-instance limiters |
| `CMS_RATE_LIMIT_PUBLIC_PER_IP` / `CMS_RATE_LIMIT_PUBLIC_PER_CLIENT` | `120` / `600` | Per minute |
| `CMS_RATE_LIMIT_MEDIA_PER_USER` | `30` | Uploads per minute |
| `CMS_ACTIVITY_RETENTION_DAYS` | `365` | Audit retention |
| `CMS_BOOTSTRAP_ADMIN_EMAIL` / `CMS_BOOTSTRAP_ADMIN_PASSWORD` | unset | First-run only |

The test-only `cms.webhooks.trust-all-tls` and `cms.webhooks.allow-private-targets`
flags must never be enabled in production; the application rejects both under the
`prod` profile at startup.

## 4. Database and migrations

- Flyway runs at startup with `validate-on-migrate=true`; Hibernate is
  `ddl-auto=validate` and never changes the schema.
- Migrations are append-only. Applied files must not be edited; checksums are validated.
- The current final migration is **V8** (`V3` is intentionally unused).
- A fresh database applies V1, V2, V4–V8. An existing V7 database applies V8 only. A
  second startup on an already-current database executes zero migrations.
- Back up PostgreSQL before deploying a schema-changing release. Migration rollback is
  not automatic; restore the database backup if a deployment must be reversed.

## 5. Production deployment

### Build

```bash
./mvnw -B clean verify
./mvnw -B -DskipTests package
```

Use the resulting executable JAR (or the project's container build) with
`SPRING_PROFILES_ACTIVE=prod`. Do not run the application from a source directory as a
production deployment.

### Media volume

Create an absolute media root with two managed subtrees and a staging directory:

```text
$MEDIA_ROOT/
  public/yyyy/MM/<uuid>.<ext>     # Nginx-readable
  private/yyyy/MM/<uuid>.<ext>    # application-only
  .staging/                       # temporary uploads
```

The application creates missing directories. The service account needs read/write/execute
on the root and files; Nginx needs read access to `public/` only. A typical Linux setup is
a dedicated `forma` user and group with `0750` directories. On Windows, grant the service
account and the web-server account equivalent NTFS permissions. Do not place
`MEDIA_ROOT` inside the JAR, classpath or a directory served by a broad static rule.

### Reverse proxy

`deploy/nginx/forma.conf` is the reference. Replace every `__PLACEHOLDER__` with the
actual domain, backend upstream and absolute media path. The reference:

- proxies `/api/` and `/actuator/health` to the application;
- serves only `MEDIA_ROOT/public` at `/media/`;
- denies dotfiles and active-content extensions;
- never aliases `MEDIA_ROOT/private`;
- forwards `Host`, `X-Forwarded-For`, `X-Forwarded-Proto` and `X-Forwarded-Host`.

The Nginx file has not been executed by `nginx -t` in this repository's automated
environment (Nginx is not installed); validate it on the target host after replacing
placeholders.

### Cookies and CORS

Production sets cookies `Secure`, `HttpOnly`, `SameSite=Lax`; the access cookie is scoped
to `/` and the refresh cookie to `/api/v1/auth`. Serve the admin over HTTPS. Set
`CMS_CORS_ALLOWED_ORIGINS` to the exact admin origin and never use `*` with credentials.
The reverse proxy must preserve the external scheme in `X-Forwarded-Proto`.

## 6. Backups and restore

### PostgreSQL

Use a libpq connection URL (not the JDBC `CMS_DB_URL`):

```bash
export PG_DATABASE_URL='postgresql://cms:password@db:5432/cms'
pg_dump --format=custom --file="forma-$(date +%F).dump" "$PG_DATABASE_URL"
pg_restore --clean --if-exists --dbname="$PG_DATABASE_URL" forma-YYYY-MM-DD.dump
```

Take a database backup before every deployment that can apply a migration. The database
contains media metadata, users, secrets encrypted with `CMS_WEBHOOK_ENC_KEY`, and audit
rows.

### Media

Back up `MEDIA_ROOT` together with the database. A filesystem snapshot (or `rsync -a`
into versioned storage) is appropriate. Keep the public and private subtrees in the same
backup so relative paths remain valid.

### Restore order

1. Stop the application (or put it in maintenance mode at the proxy).
2. Restore PostgreSQL from the matching dump.
3. Restore `MEDIA_ROOT` to the same absolute path.
4. Restore the same `CMS_WEBHOOK_ENC_KEY`; otherwise stored webhook secrets cannot be
   decrypted and must be rotated.
5. Start the application and verify `/actuator/health`.

Orphan files are cleaned conservatively by the scheduled cleanup after the configured
retention. The cleanup never removes an active database-backed file.

## 7. Operations

- Health: `GET /actuator/health` (public, minimal). The admin health endpoint requires
  `settings:read`.
- Logs: application logs go to stdout and, in prod, `CMS_LOG_FILE`. Security events use
  the `SECURITY` logger. Tokens, passwords, cookies and webhook secrets are not logged.
- Publishing scheduler: runs in-process every 30 s; row locks prevent duplicate
  publication. A manual tick is available at
  `POST /api/v1/admin/publishing/run-scheduler` with `publishing:manage`.
- Webhook worker: claims due deliveries with `SKIP LOCKED` and a lease, then sends over
  HTTPS outside any database transaction. Failed attempts retry with backoff.
- Media cleanup: removes stale staging files and old files with no active database row.
- Rate limiting: in-memory and per instance. With multiple instances the effective
  public limit is up to N × the configured value; Redis is not part of this release.

## 8. Known limitations

- No SMTP delivery: password reset/activation tokens are visible only in development
  (`cms.security.reset.log-tokens`/`expose-token`) or through an admin response when that
  flag is enabled. Production leaves both off.
- Public media visibility is an explicit per-asset setting; any caller with
  `media:create`/`media:update` can publish a public asset.
- Webhook delivery is at-least-once. A crash after the remote endpoint accepts a request
  but before the database write can cause a retry with the same delivery id.
- A crash between a media file move and the database commit can leave an unreferenced
  file; retention cleanup handles it. The inverse (database row pointing at a missing
  file) is reported by cleanup and requires operator attention.
- The development Compose file passes `docker compose config`; Nginx and a production
  Compose deployment were not validated in the automated environment (only the
  development Compose file is tracked). No automated dependency-CVE scan is configured;
  run the organization's scanner against the packaged JAR before release.
- The frontend integration and its real browser walkthrough are outside this backend
  repository and are deferred.
