# Redis integration plan (deferred)

Phase 8 deliberately ships **no Redis dependency and no Redis container**. The deferred
distributed features are listed here so the eventual change is a scoped, reviewable step
rather than a redesign. Until then, every limitation below is per application instance and
must be documented in operational runbooks.

## 1. Current in-memory components

| Concern | Current implementation | Single-instance limitation |
| --- | --- | --- |
| Rate limiting | `security.ratelimit.RateLimiter` — bounded map, scheduled eviction, salted hashed keys | Two instances each allow the full limit; a client can double its effective rate by hitting both |
| Webhook delivery | PostgreSQL outbox + `SKIP LOCKED` claim | Already multi-instance safe; Redis is not required |
| Publication scheduler | PostgreSQL row locks + due-time re-check | Duplicate suppression works, but every instance polls |
| Activity/audit writes | Synchronous in the business transaction | No Redis involvement |

## 2. Planned integration points

1. **Rate limiting** — move buckets to Redis atomic counters (`INCR` + expiry, or a Lua
   script for sliding windows) while keeping the same bucket names, limits and `429`
   envelope. Keys must stay hashed; never store raw IPs. Buckets: `auth:login:ip`,
   `auth:login:email`, `auth:refresh:ip`, `auth:forgot:ip`, `auth:forgot:email`,
   `public:ip`, `public:client`, `media:upload:user`.
2. **Distributed scheduler lock** — a short-lived Redis lock (SET NX PX with a fencing
   token) around each scheduler tick, so only one instance performs due-publication work.
   PostgreSQL row locks remain the correctness backstop.
3. **Optional cache** — public delivery responses (types, menus, settings) keyed by
   `locale + ETag`, invalidated on publish/unpublish/settings change. PostgreSQL remains the
   source of truth; a cache miss must never change response semantics.
4. **Worker coordination metrics** — Redis is *not* a queue for webhooks. The durable
   outbox stays in PostgreSQL; Redis would only carry advisory metrics or a wake-up signal.

## 3. Non-goals

- No Redis-backed sessions or refresh-token storage; the database remains authoritative.
- No Redis pub/sub for webhooks or activity logs.
- No Redis-only state that cannot be rebuilt from PostgreSQL.

## 4. Migration checklist (when approved)

- Add the client dependency and a `spring.data.redis` configuration block with a
  fail-fast health check.
- Keep the in-memory implementation behind the existing abstraction and select it with
  `cms.rate-limit.backend=memory|redis` so local development needs no Redis.
- Add integration tests with a Redis Testcontainer for atomicity, expiry and concurrency.
- Update `docs/SECURITY.md` §14 and the README to remove the single-instance caveat.
- Confirm no secrets or Redis URLs with credentials are committed.
