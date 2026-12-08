# Forma CMS — Project Structure & Architectural Rules

> Status: **Phase 7 implemented.** This document is normative. Any code that contradicts
> it is a defect, unless this document is amended in the same change and the amendment
> is called out.

---

## 1. Scope and architectural style

Forma CMS is a **modular monolith**: one Spring Boot process, one PostgreSQL database,
one deployment artifact, but business capabilities are organized as independent modules
with explicit dependency directions.

Guiding constraints (confirmed product decisions):

| Decision | Consequence |
| --- | --- |
| **Single workspace** | No tenant/workspace columns, no workspace switching, one global configuration. Module boundaries stay clean so multi-workspace could be added later without requiring it now. |
| **Two API surfaces** | `/api/v1/admin/**` (authenticated CMS administration) and `/api/v1/public/**` (anonymous, read-only, published content only). The public surface lives in its own module and cannot read draft data. |
| **Schema-driven content** | Content types, fields, components and dynamic zones are **data**, not tables. Entry values live in `jsonb`. No DDL is generated from administrator input. |
| **Relational where it matters** | Users, roles, permissions, content-type/component definitions, media metadata, entry↔entry relations, entry↔media references, refresh tokens and API clients are real tables with constraints and indexes. |

Explicit non-goals for v1: multi-tenancy, content replication between instances,
plugin marketplace, GraphQL, database-level RLS, storing binaries in PostgreSQL.

---

## 2. Repository layout

The Maven project root is this directory (where `pom.xml` and `mvnw` live).

```
CmsApplication.java
common/          cross-cutting primitives, no business knowledge
config/          configuration properties + Spring wiring
security/        authentication/authorization infrastructure only
auth/            login, refresh, logout, CSRF bootstrap, password reset
user/            user administration
role/            roles and permission grants
permission/      permission catalog (module × action)
contenttype/     content-type definitions, fields, versions, validation config
component/       reusable component definitions + dynamic-zone rules
entry/           dynamic entries (JSONB), relations, revisions
media/           filesystem storage + metadata
publishing/      status machine, review, approval, scheduling
delivery/        PUBLIC API ONLY (read-only projections)
locale/          locale configuration
menu/            hierarchical, localized menus
settings/        singleton global settings
apiclient/       API client credentials and scopes
webhook/         endpoints, signing, delivery log, retries
activitylog/     audit trail
```

`delivery` is the only package added to the structure proposed in the brief.
Justification: keeping the public read model in a separate module makes
"public code cannot see drafts" a compile-time property (the module has no
access to the entry write services or to `entry.repository` write methods),
instead of a convention that can be violated by accident.

```
com.cms
├── CmsApplication.java
├── common
│   ├── domain        AuditableEntity, BaseUuidEntity, StatusEnums (shared value enums)
│   ├── exception     ApiException, NotFoundException, ConflictException, ErrorCode, GlobalExceptionHandler
│   ├── response      ApiResponse, PageResponse, ErrorBody, FieldError
│   ├── validation    Slug, LocaleCode, FieldKey, HexColor validators + shared validators
│   └── util          Slugs, Json, Ids, ClockProvider
├── config
│   ├── JacksonConfig, JpaAuditingConfig, OpenApiConfig, WebMvcConfig
│   └── properties    JwtProperties, CookieProperties, CorsProperties, StorageProperties, UploadProperties
├── security
│   ├── config        SecurityConfig, MethodSecurityConfig
│   ├── jwt           JwtService, JwtClaims, JwtVerifier
│   ├── filter        JwtAuthenticationFilter, ApiClientAuthenticationFilter, RequestIdFilter, RateLimitFilter
│   ├── handler       RestAuthenticationEntryPoint, RestAccessDeniedHandler
│   ├── cookie        CookieFactory (access, refresh, csrf)
│   └── service       CmsUserDetailsService, CurrentUser, PermissionEvaluator (AuthorizationService)
├── auth
│   ├── api           AuthController
│   ├── dto           LoginRequest, AuthSessionResponse, CsrfTokenResponse, ...
│   └── service       AuthService, RefreshTokenService, PasswordResetService
├── user
│   ├── api           UserController (admin), ProfileController
│   ├── domain        User
│   ├── repository    UserRepository
│   ├── service       UserService, UserQueryService
│   ├── mapper        UserMapper
│   └── dto           UserResponse, CreateUserRequest, UpdateUserRequest, UserFilter
├── role              (same internal layers)
├── permission        (same internal layers)
├── contenttype
├── component
├── entry
├── media
├── publishing
├── delivery
├── locale
├── menu
├── settings
├── apiclient
├── webhook
└── activitylog
```

Each business module uses the same five internal packages, only the ones it needs:

```
<module>/
├── api/             @RestController classes (admin, and public only in delivery)
├── dto/             request/response records, filters, projections (never entities)
├── domain/          JPA entities and enums owned by the module
├── repository/      Spring Data JPA repositories (module-private)
├── service/         business logic, transaction boundaries
└── mapper/          entity ⇄ DTO conversion (static methods, no Spring bean needed)
```

`domain`, `repository` and `mapper` are **module-private by convention**; only
`service` (and `api` for its own controllers) may be referenced from another module.

Phase 5 keeps that boundary for entries: `contenttype.service.EntrySchemaService` is the
read-only bridge that returns `EntrySchemaSpec`/`EntryFieldSpec` records, so the entry
module never imports content-type entities or repositories. `entry.service.EntryUsageAdapter`
implements the Phase 4 `EntryUsagePort`; the content-type module depends only on the port.
`entry/repository/EntryQueryRepository` owns the parameterized JSONB list query, and
`entry/repository/EntryReferenceLookup` serves relation/reverse-lookup reads in single
joins (no per-row schema loads).

Phase 6 keeps media and entry independent at the repository level:
`media.service.MediaReferencePort` is implemented by `MediaReferenceGuard` and called by
entry writes to lock and validate asset ids; `media.service.MediaUsagePort` is
implemented by `entry.service.EntryMediaUsageAdapter` and called by media deletion. Media
never imports entry entities/repositories, and entry never imports media repositories.
`LocalFileStorage` is the only filesystem boundary; controllers and JPA entities never
see absolute paths or bytes.

Phase 7 adds three modules without reversing a dependency:

- `publishing` declares `EntryLifecyclePort`, implemented by `entry.service.EntryLifecycleAdapter`.
  Entry does not import publishing. The publishing service takes entry row locks in its own
  JDBC repository and calls entry/content-type/media services for validation and reference
  work; it never injects another module's repository.
- `delivery` owns `DeliveryRepository`, a read-only JDBC repository whose entry queries
  select only `published_data` and whose joins return no admin fields. It depends on the
  `LocaleService` read API and a small settings adapter, not on admin controllers or entry
  write services. Public menu and settings routes are provided by their own modules.
- `locale` owns locale CRUD and fallback-chain resolution. Entry and settings depend on
  narrow ports (`EntryLocalePort`, `LocaleReferenceCounter`) instead of the locale
  repository, keeping locale deletion guards transactional without a bidirectional
  dependency.

Lifecycle notifications use `ApplicationEventPublisher` with `@TransactionalEventListener`
and `fallbackExecution = false`, so a rolled-back transition emits nothing. The
activity-log and webhook modules consume the synchronous `ActivityEvent` inside the same
business transaction.

---

## 3. Module responsibilities

| Module | Owns | Must not |
| --- | --- | --- |
| `common` | Response envelope, exception hierarchy, error codes, base entities, shared value enums | Know any business module |
| `config` | `@ConfigurationProperties`, Jackson, auditing, OpenAPI, MVC wiring | Contain business logic |
| `security` | Spring Security config, JWT, API-client auth, CSRF, cookie factory, authorization service | Implement login/refresh flows (that is `auth`) |
| `auth` | Credential verification, token issuance/rotation/revocation, password reset | Manage user profiles or roles |
| `user` | User CRUD, activation, role assignment, password change (admin-initiated) | Enforce permissions itself (delegates to `security.PermissionEvaluator`) |
| `role` | Role CRUD, permission grants, role deletion guard | Decide what a permission means |
| `permission` | Static permission catalog (`module`, `action`), seeded reference data | Grant anything |
| `contenttype` | Content type + field definitions, schema versions, field validation config, activation | Store entry data |
| `component` | Component definitions (kind = COMPONENT), nesting rules, cycle/depth validation | Duplicate the content-type aggregate |
| `entry` | Entry CRUD, JSONB values, schema-driven validation, relations, media references, revisions | Publish, unpublish, or schedule |
| `media` | File writes/reads on disk, metadata, reference counting, delete policy | Serve admin-only bytes through the public path |
| `publishing` | Status machine, review/approval, scheduled publication, published snapshot | Own entry editing |
| `delivery` | Read-only public projections of published snapshots | Read `entry.data`, drafts, or admin metadata |
| `locale` | Locale catalog, default/fallback rules, enable/disable | Translate values |
| `menu` | Menu definitions and nested items per locale | Resolve entry links into full documents |
| `settings` | Singleton global settings | Store secrets |
| `apiclient` | API client creation, scopes, hash storage, revocation, last-used | Issue user JWTs |
| `webhook` | Endpoint config, HMAC signing, delivery, retries, SSRF guard | Block a request thread while delivering |
| `activitylog` | Append-only audit records + read API | Store secrets, tokens, or request bodies |

---

## 4. Dependency rules

Allowed directions (an arrow means "may depend on"):

```
api → service → repository → domain
api → dto        service → dto, mapper
mapper → domain, dto
```

Cross-module rules:

1. `common` depends on nothing inside `com.cms`.
2. `security` may depend on `user`, `role`, `permission` (read-only queries through
   their services or dedicated `*QueryService` beans) and on `common`, `config`.
3. No module may depend on `delivery`. `delivery` depends on `entry`, `contenttype`,
   `media` and `locale` **read models only**; it has its own read-only repository rather
   than importing their repositories. Menu/settings delivery lives in those modules.
4. `publishing` may call `entry` services; `entry` **must not** call `publishing`
   (no cycles). Publication transitions are publishing's responsibility; entry
   editing is entry's.
5. `component` may read `contenttype`'s domain/repository because components are the
   same aggregate with `kind = COMPONENT`. `contenttype` never depends on `component`;
   it calls a `ComponentRules` interface it declares and `component` implements.
6. `media` is referenced by `entry` through IDs only. `media` never imports `entry`;
   reference counting is done through `entry`'s published read-only query
   (`EntryReferenceQuery` implemented in `entry`, consumed by `media`).
7. `activitylog` is written through an application event (`ActivityEvent`) published by
   modules and consumed asynchronously by `activitylog`; no module imports
   `activitylog`'s service.
8. `webhook` is triggered by events (`ContentPublishedEvent`, `MediaUploadedEvent`, …);
   no module imports `webhook`'s service.
9. A module may never inject another module's `repository` bean. If data is needed,
   the owning module exposes a query service.

Enforced by review + a package-cycle check in the Phase 10 quality gate
(ArchUnit test is acceptable but optional; if added it is a test-only dependency).

---

## 5. Naming conventions

| Kind | Convention | Example |
| --- | --- | --- |
| REST controller | `<Resource>Controller` in `<module>.api` | `ContentTypeController`, `PublicEntryController` |
| Service | `<Resource>Service` (write) / `<Resource>QueryService` (read-only) | `EntryService`, `EntryQueryService` |
| Repository | `<Entity>Repository` | `EntryRepository` |
| Entity | Singular noun, no suffix | `Entry`, `ContentType`, `MediaAsset` |
| DTO request | `Create<X>Request`, `Update<X>Request`, `<X>Filter` | `CreateEntryRequest` |
| DTO response | `<X>Response`, `<X>SummaryResponse` | `EntryResponse` |
| Mapper | `<X>Mapper` with static methods | `EntryMapper` |
| Enum | Singular, `SCREAMING_SNAKE_CASE` values | `EntryStatus.IN_REVIEW` |
| DB table | `snake_case`, plural | `content_types`, `entry_relations` |
| DB column | `snake_case`, FK `<entity>_id` | `content_type_id` |
| DB migration | `V<n>__<snake_case_description>.sql` | `V3__create_entries.sql` |
| Package | lowercase, one word per segment | `com.cms.contenttype` |
| Test | `<Class>Test` (unit), `<Class>IT` (integration) | `JwtServiceTest`, `AuthFlowIT` |

Wire format uses **camelCase** JSON keys to match the existing TypeScript types.
Database uses snake_case. Conversion happens in Jackson configuration and mappers,
never in controllers.

---

## 6. Layer responsibilities

### Controllers
- One controller per resource surface; map HTTP to a single service call.
- Own: `@Valid` request binding, `@PreAuthorize` permission annotations, building the
  response envelope, HTTP status codes, `Location` headers.
- Never: business rules, transactions, entity access, `Repository` injection,
  `try/catch` around service calls (the global handler does that).
- Controllers stay thin; a controller method should not exceed ~15 lines.

### Services
- Own: business rules, invariants, transaction boundaries, cross-aggregate coordination.
- Take and return DTOs or explicit command/result objects at module boundaries;
  entities stay inside the module.
- Throw `ApiException` subclasses with a stable `ErrorCode`; never return `null` for a
  missing required resource, never catch-and-ignore.
- Publish domain events after the state change, before commit (`@TransactionalEventListener`
  handles after-commit semantics).

### Repositories
- Spring Data JPA interfaces only; no `@Query` with string concatenation of user input.
- Dynamic filtering uses JPA `Specification` (criteria API) with typed predicates, or
  parameterized native queries for JSONB filters.
- Every list endpoint has an explicit `Pageable` and a bounded page size.
- No business logic, no DTO projection logic beyond simple interface projections.

### DTOs and entities
- Entities are never serialized: no entity type appears in a controller signature.
- Request DTOs are immutable records with Bean Validation annotations.
- Response DTOs are records built by mappers.
- Entities are mutable JPA classes with protected no-arg constructors and static
  factory methods for creation; setters only where JPA or a service genuinely needs them.

### Mappers
- Static methods in `<X>Mapper`; no MapStruct (keeps the dependency surface small and
  the mapping explicit, which matters for JSONB shapes).
- Mapper has no repository access and no business decisions.
- Mapping entity → DTO happens inside the transaction that loaded the entity, so no
  lazy-initialization surprises.

---

## 7. JSONB content values

1. `entries.data` and `entries.published_data` are `jsonb` columns keyed by
   `field.key` — never by label, never by field UUID.
2. Field keys are immutable once a content type has entries. Renaming a field changes
   `name` only. Deleting a field removes it from the schema but **never** rewrites
   existing JSONB; the editor ignores unknown keys and the API can return them under
   `_unmapped` only when an explicit `includeUnmapped=true` admin flag is used.
3. Values are written through a single `JsonNode`-based validator
   (`FieldValueValidator`) that enforces type, required, options, bounds, relation
   targets, component membership and depth.
4. JSONB is never read with `SELECT *` and never filtered by arbitrary user paths.
   Admin filtering uses a validated allowlist: only fields declared on the content
   type and only operators with a typed meaning (`eq`, `ne`, `in`, `gt`, `gte`,
   `lt`, `lte`, `contains`, `exists`).
5. Indexes are added only when a measured query needs one (Phase 5/10). Default is
   `GIN (data jsonb_path_ops)` on `entries.data` only when JSONB filtering is enabled
   for a content type, plus btree indexes on `status`, `(content_type_id, locale)`,
   `slug`, `published_at`.

---

## 8. Response and error conventions

Success envelope:

```json
{
  "data": { },
  "meta": { "requestId": "…", "timestamp": "2026-01-01T00:00:00Z" }
}
```

Paginated success:

```json
{
  "data": [ ],
  "meta": {
    "page": 1, "size": 25, "totalElements": 132, "totalPages": 6,
    "hasNext": true, "requestId": "…", "timestamp": "…"
  }
}
```

Error envelope (same shape for every module and both API surfaces):

```json
{
  "error": {
    "code": "ENTRY_VALIDATION_FAILED",
    "message": "Entry data is invalid.",
    "traceId": "…",
    "fields": [{ "path": "data.title", "code": "REQUIRED", "message": "Title is required" }]
  }
}
```

- `code` is a stable enum value (clients may branch on it); `message` is human-readable
  and safe to display; stack traces and SQL never appear.
- HTTP status is always semantically correct: 400 malformed/validation, 401
  unauthenticated, 403 authenticated-but-not-permitted, 404 missing or hidden, 409
  conflict/version mismatch/duplicate, 413 payload too large, 415 unsupported media
  type, 422 domain rule violation, 429 rate limited, 500 unexpected.
- One `GlobalExceptionHandler` (`@RestControllerAdvice`) contains all exception mapping.
  No controller-level `@ExceptionHandler`.

---

## 9. Transactions

- `@Transactional` on service methods only, never on controllers or repositories.
- Read paths: `@Transactional(readOnly = true)`.
- One transaction per use case. Cross-module writes that must be atomic (publish =
  status + snapshot + revision + activity event + webhook scheduling) happen in the
  publishing service's single transaction.
- External I/O (webhook HTTP calls, file writes) never happens inside a database
  transaction. Media writes the file first, then inserts metadata; on metadata failure
  it deletes the orphan file. Webhooks are dispatched after commit, asynchronously.
- Optimistic locking (`@Version`) on `entries`, `content_types` and `settings` so
  concurrent editor saves fail with `409 CONCURRENT_MODIFICATION` instead of silently
  losing a write.
- Token rotation uses `@Transactional` + row lock (`SELECT … FOR UPDATE`) — see
  SECURITY.md §7.
- N+1 avoidance: list queries use `@EntityGraph` or explicit fetch joins; DTO
  projections are used where full aggregates are not needed.

---

## 10. Validation rules

Three layers, each with a distinct job:

1. **Transport validation** — Bean Validation on request records (`@NotBlank`,
   `@Size`, `@Pattern`, `@Valid` nesting). Produces 400 with `fields[]`.
2. **Domain validation** — service-level rules that need the database or the schema:
   uniqueness of `apiId`/slug, field-key immutability, allowed status transitions,
   component cycles, relation targets, media reference integrity. Produces 409/422
   with a stable `ErrorCode`.
3. **Dynamic content validation** — `FieldValueValidator` walks the content type's
   fields against the submitted JSONB and enforces per-field configuration: required,
   localized presence, type/shape, `min`/`max`, `minLength`/`maxLength`, `precision`,
   option membership, relation target type, media type restriction, component
   allowed list, dynamic zone depth. Produces 422 `ENTRY_VALIDATION_FAILED` with one
   `fields[]` entry per offending field path (`data.sections[0].heading`).

Validation messages are produced in the service/validator layer, never in entities.
A field's `required` flag means "required when the entry is submitted for review or
published", and "required on save" only for `Single Type` entries — this mirrors the
frontend, which allows saving incomplete drafts but blocks submit/publish.

---

## 11. Configuration and profiles

- `application.yml` holds defaults and `${ENV_VAR:default}` placeholders only. It sets
  **no default profile**: an environment must state `dev`, `test` or `prod`, so a
  deployment can never fall back to development database credentials.
- `application-dev.yml`: local PostgreSQL (`localhost:5433/cms`, the Compose port; a
  native service already owns 5432 on the development host), permissive CORS for
  `http://localhost:3000`, human-readable SQL logging, media root `./.data/media`.
- `application-test.yml`: used by Testcontainers integration tests; the datasource is
  supplied by the container, Flyway runs, SQL logging is off.
- `application-prod.yml`: no SQL logging, `Secure` cookies, strict CORS list, Flyway
  `clean` disabled, actuator exposure limited to `health,info`. Every datasource and
  CORS value is a required environment variable with **no default** — the application
  fails to start rather than inventing one.
- Every secret comes from the environment. Nothing sensitive has a working default.
- `spring.jpa.hibernate.ddl-auto=validate` in every profile. Flyway owns the schema.

---

## 12. Testing structure

```
src/test/java/com/cms/
├── unit/            plain JUnit 5 + Mockito, no Spring context
└── integration/     @SpringBootTest + Testcontainers PostgreSQL 16
```

- Unit tests cover: JWT claims/expiry, password hashing, refresh rotation and reuse
  detection logic (with mocked repositories), field validation, slug generation,
  status machine, HMAC signature, SSRF host classification, path-traversal rejection.
- Integration tests cover: Flyway migration on a clean database, auth flows over
  MockMvc with real cookies, RBAC enforcement, JSONB round-trips, relation integrity,
  pagination, concurrent publish, scheduler idempotency, media upload to a temp
  directory.
- Repository behavior is never validated only with mocks: every JPA query/constraint
  claim has at least one Testcontainers test.
- Target: all security and entry/publishing flows have integration coverage; unit
  tests cover pure logic edges (expiry boundaries, reuse, precision).

---

## 13. Documented deviations from the brief's suggested structure

| Suggestion | Decision | Reason |
| --- | --- | --- |
| `contenttype` + `component` as fully independent modules | `component` owns component-specific rules but shares `contenttype`'s aggregate | Components *are* content types with `kind = COMPONENT` in the frontend model (`schemas[]` holds both). Duplicating the entity would fork the schema. |
| `security` only | plus `auth` module | Keeping credential/token flows out of `security` prevents the security config package from growing into a service layer and keeps token logic testable in isolation. |
| — | added `delivery` module | Enforces the Admin/Public API split structurally, not by convention. |
| — | `activitylog` and `webhook` fed by application events | Prevents write-path coupling and keeps request latency independent of webhook I/O. |
| Event bus as an interface | `common.event.ActivityEvent` + `Events` | Business modules publish a small shared record and never import `activitylog` or `webhook`. The activity recorder and webhook outbox are synchronous transactional listeners, so a committed change always has its audit row and outbox entry, and a rollback leaves neither. |
| JDBC repositories for Phase 8 modules | `settings`, `menu`, `apiclient`, `webhook`, `activitylog` use `JdbcTemplate`, not JPA entities | `text[]`, `bytea`, `jsonb` payloads and `SKIP LOCKED` claims are clearer in SQL, and avoiding new Hibernate mappings keeps `ddl-auto=validate` simple. Existing JPA modules are unchanged. |
| Public API security | `security.filter.PublicApiFilter` before `CsrfFilter`, `/api/v1/public/**` only | API-client bearer auth must never touch admin routes or cookie CSRF. The filter never reads cookies and fails closed on a bad token. |
