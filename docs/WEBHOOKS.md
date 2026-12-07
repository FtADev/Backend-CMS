# Webhooks

Phase 8 delivers signed, asynchronous HTTP callbacks for the events listed below. Endpoints
are managed through `/api/v1/admin/webhooks`; delivery is performed by a durable worker
reading a PostgreSQL outbox, not by an in-memory `@Async` queue, so a restart never loses a
pending delivery.

## 1. Endpoint management

| Method | Path | Permission |
| --- | --- | --- |
| GET | `/api/v1/admin/webhooks` | `webhooks:read` |
| GET | `/api/v1/admin/webhooks/{id}` | `webhooks:read` |
| POST | `/api/v1/admin/webhooks` | `webhooks:create` |
| PATCH | `/api/v1/admin/webhooks/{id}` | `webhooks:update` |
| DELETE | `/api/v1/admin/webhooks/{id}` | `webhooks:delete` |
| POST | `/api/v1/admin/webhooks/{id}/rotate-secret` | `webhooks:manage` |
| GET | `/api/v1/admin/webhooks/{id}/deliveries` | `webhooks:read` |
| POST | `/api/v1/admin/webhooks/{id}/test` | `webhooks:manage` |
| POST | `/api/v1/admin/webhooks/deliveries/{deliveryId}/redeliver` | `webhooks:manage` |

Create body: `{name, url, events[], enabled?}`. The `201` response includes the plaintext
`secret` **once**; every later response exposes only `secretPrefix` (`whsec_xxxxxxxx`).
Delete removes the endpoint and its delivery history (audit of the deletion remains in the
activity log).

## 2. Secret management

- 32 bytes from `SecureRandom`, Base64URL without padding.
- Stored as AES-256-GCM ciphertext: `iv (12 bytes) || ciphertext || tag (16 bytes)` with a
  fresh random IV per encryption. The plaintext is needed to compute HMACs, so it must be
  recoverable; it is never stored unencrypted.
- Key: `CMS_WEBHOOK_ENC_KEY`, the base64 form of exactly 32 bytes. Production startup fails
  when it is missing, not base64, or not 32 bytes. The test profile uses a fixed key.
- Rotating the secret replaces `secret_ciphertext`; the previous secret stops verifying
  immediately. Rotating `CMS_WEBHOOK_ENC_KEY` makes existing ciphertexts undecryptable —
  rotate every endpoint secret after a key change (or re-encrypt out of band).
- Secrets, signature headers and payloads are never logged. The only secret ever returned by
  the API is the one-time create/rotate value.

Generate a key:

```bash
python -c "import os,base64; print(base64.b64encode(os.urandom(32)).decode())"
```

## 3. Events and payload

Subscribed events: `content.created`, `content.updated`, `content.published`,
`content.unpublished`, `content.deleted`, `media.uploaded`, `media.deleted`,
`user.created`, `user.updated`, `role.updated`, `settings.updated`, plus the synthetic
`ping` used by `POST /{id}/test`.

Envelope (the `data` object is event-specific and redacted):

```json
{
  "id": "evt_9f0c…",
  "type": "content.published",
  "occurredAt": "2026-12-07T10:00:00Z",
  "data": { "entityType": "entry", "entityId": "0f1e…", "slug": "a-guide" }
}
```

Only public identifiers and safe metadata are included. Passwords, tokens, cookies,
authorization headers, draft content, private media paths, full user records and request
bodies never enter a payload. `MetadataRedactor` is applied to the originating event's
metadata before serialization, so a key such as `password` or `token` cannot leak through an
event that carries it.

Payloads are stored in `webhook_deliveries.payload` as `jsonb`; PostgreSQL normalizes the
JSON text (key order and spacing). Signing and sending use the exact bytes read back from
that column, so a verifier that hashes the received body always matches.

Headers:

```
X-Forma-Event: content.published
X-Forma-Delivery: <delivery uuid>
X-Forma-Signature: t=1765100000,v1=<hex hmac-sha256(t + "." + rawBody)>
```

## 4. Signature verification

1. Parse `t` and `v1` from `X-Forma-Signature`.
2. Compute `HMAC-SHA256(secret, t + "." + rawRequestBody)` and hex-encode it.
3. Compare with a constant-time comparison.
4. Reject a timestamp outside your tolerance (for example ±5 minutes) to bound replay.

Node example:

```js
const crypto = require("node:crypto");
const [t, v1] = header.split(",").map((p) => p.split("=")[1]);
const expected = crypto.createHmac("sha256", secret)
  .update(`${t}.${rawBody}`).digest("hex");
if (!crypto.timingSafeEqual(Buffer.from(expected), Buffer.from(v1))) throw new Error("bad signature");
```

Use the **raw** request body bytes. Re-serializing the parsed JSON changes the bytes and
breaks the signature.

## 5. Durable delivery and retries

1. A business service publishes an `ActivityEvent` inside its transaction.
2. `WebhookOutbox` (a transactional event listener) inserts one `webhook_deliveries` row per
   matching enabled endpoint in the same transaction. A rolled-back business action creates
   no delivery.
3. `WebhookDeliveryWorker` claims due rows with `UPDATE … SKIP LOCKED` and a short lease,
   incrementing `attempt` at claim time; two instances cannot send the same attempt.
4. HTTP I/O happens outside any database transaction; the outcome is written back in a
   separate short transaction.

Retry schedule (max 5 attempts): 1 minute, 5 minutes, 15 minutes, 1 hour. After the fifth
failed attempt `next_retry_at` is set to `NULL` and the row is terminal. `2xx` is success;
every other status (including `3xx`), timeout or connection error is a failure. Redirects are
never followed; a `3xx` is recorded as a failure. Response bodies are capped at 16 KB,
discarded, and never stored.

Recorded per attempt: `attempt`, `status_code`, `succeeded`, `duration_ms`, `attempted_at`,
`next_retry_at`, and a sanitized `error` summary (no bodies, no secrets).

History is capped at the newest 100 rows per endpoint and pruned after 30 days
(`cms.webhooks.retention`). Redelivery enqueues a **new** delivery row linked through
`parent_delivery_id`, so the original attempt remains intact.

## 6. SSRF protection

Enforced at endpoint create/update **and again immediately before every delivery**:

- `https` only; `http` is rejected.
- URL credentials (`user:pass@`), malformed hosts and non-http schemes are rejected.
- DNS is resolved and every address is checked: loopback, RFC1918, link-local, multicast,
  unspecified, IPv6 loopback/unique-local, IPv4-mapped IPv6 pointing at a prohibited range,
  and cloud metadata (`169.254.169.254`, `fd00:ec2::254`) are prohibited.
- The connection is pinned to the validated address while TLS still verifies the hostname
  (SNI + hostname verification), preventing DNS rebinding between validation and connect.
- Redirects are disabled.
- Connect timeout 3 s, request timeout 5 s, response body 16 KB.
- Optional `cms.webhooks.allowed-hosts` restricts destinations to an explicit allowlist.

Limitations: the guard cannot protect against a target that itself proxies to internal
services, and it does not replace egress firewall rules. Deployments that accept
user-supplied webhook URLs should also block private ranges at the network layer.

## 7. Configuration

| Variable | Default | Purpose |
| --- | --- | --- |
| `CMS_WEBHOOK_ENC_KEY` | none | Base64 32-byte AES key. Required in `prod`. |
| `CMS_WEBHOOK_WORKER_ENABLED` | `true` | Run the scheduled delivery worker. |
| `CMS_WEBHOOK_WORKER_INTERVAL_MS` | `5000` | Poll interval. |
| `CMS_WEBHOOKS_ALLOWED_HOSTS` | empty | Comma-separated destination allowlist. |
| `CMS_WEBHOOKS_TRUST_ALL_TLS` | `false` | **Test only**; rejected in `prod`. |
| `CMS_WEBHOOKS_ALLOW_PRIVATE_TARGETS` | `false` | **Test only**; rejected in `prod`. |

## 8. Troubleshooting

- **No deliveries at all** — check the endpoint is `enabled`, the event name matches exactly,
  and the business action actually committed. A rolled-back transaction intentionally emits
  nothing.
- **`next_retry_at` is `NULL` and `succeeded` is false** — the five-attempt budget is spent.
  Fix the endpoint and use redeliver, or create a new endpoint.
- **Signature mismatch** — verify against the raw body, use the current secret (rotation
  invalidates old secrets), and include `t + "."` exactly.
- **Endpoint rejects with `403` from the guard** — the hostname resolves to a private or
  metadata address, or is missing from `allowed-hosts`.
- **Repeated `3xx`** — redirects are intentionally not followed; point the endpoint at the
  final URL.
