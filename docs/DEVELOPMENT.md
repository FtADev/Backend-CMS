# Forma CMS — Development Guide

Operational instructions for running the backend locally. Architectural rules live in
[PROJECT_STRUCTURE.md](PROJECT_STRUCTURE.md); configuration rules in
[SECURITY.md](SECURITY.md); schema rules in [DATABASE.md](DATABASE.md).

---

## 1. Prerequisites

| Tool | Version | Notes |
| --- | --- | --- |
| JDK | 21 | `JAVA_HOME` must point at it; `./mvnw` honours it. On this host `java` on `PATH` is 1.8, so always use the wrapper. |
| Maven | via `./mvnw` | Wrapper resolves Maven 3.10.2; no system install needed. |
| Docker Desktop | running | Required for `docker-compose.dev.yml` and for Testcontainers integration tests. |
| PostgreSQL | 16 (`postgres:16-alpine`) | Supplied by Compose locally and by Testcontainers in tests. |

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
| `http://localhost:8080/api/v1/admin/health` | public (Phase 1) | Application + database status |
| `http://localhost:8080/actuator/health` | public | Minimal liveness/readiness |

Everything else is authenticated by default. Phase 2 adds login/refresh and the
permission gate; the health route then moves behind `settings:read` if the operations
screen requires it.

Every response carries `X-Request-ID`; error responses repeat it as `error.traceId`.

---

## 5. Tests

```bash
./mvnw test        # unit tests only (*Test)
./mvnw verify      # unit + integration tests (*IT), Testcontainers PostgreSQL 16
```

Integration tests share one PostgreSQL container per JVM and start it in a static
initializer. If Docker is not running the suite fails; it is never skipped.

---

## 6. Database access

```bash
docker exec -it forma-cms-postgres psql -U cms -d cms
```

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
