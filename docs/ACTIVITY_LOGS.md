# Activity logs

`activity_logs` is the append-only audit trail. It is written by a transactional event
listener in the same transaction as the business change, so a committed action always has its
audit row and a rolled-back action never leaves one. There is no create, update or delete
API; only reads and a retention prune.

## 1. Read API

| Method | Path | Permission |
| --- | --- | --- |
| GET | `/api/v1/admin/activity-logs` | `activity-logs:read` |
| GET | `/api/v1/admin/activity-logs/{id}` | `activity-logs:read` |

Filters: `actorId`, `action`, `entityType`, `entityId`, `from`, `to` (ISO-8601 instants),
`page`, `size` (1–100, default 25) and `sort`. Only `createdAt` may be sorted
(`createdAt` or `createdAt,desc`); any other field is `400 INVALID_SORT`. Results are returned
as the standard paged envelope.

```json
{
  "data": [
    {
      "id": "8c2b…",
      "actorId": "3a71…",
      "actorLabel": "Ada Lovelace",
      "action": "content.published",
      "entityType": "entry",
      "entityId": "0f1e…",
      "summary": "Entry published",
      "metadata": { "locale": "en", "slug": "a-guide" },
      "createdAt": "2026-12-07T10:00:00Z"
    }
  ],
  "meta": { "page": 1, "size": 25, "total": 1, "totalPages": 1 }
}
```

`actorId` is the user UUID or the API-client UUID as text. `entityId` is `varchar(64)` so
locale codes (and other non-UUID identifiers) can be recorded without a cast.

## 2. Event coverage

| Area | Actions |
| --- | --- |
| Authentication | `auth.login.succeeded`, `auth.login.failed`, `auth.logout`, `auth.password.changed`, `auth.password.reset` |
| Users | `user.created`, `user.updated`, `user.activated`, `user.deactivated` |
| Roles | `role.created`, `role.updated`, `role.deleted`, `role.permissions.updated` |
| Content model | `content-type.*`, `component.*` |
| Entries | `content.created`, `content.updated`, `content.deleted` |
| Publishing | `content.submitted`, `content.approved`, `content.rejected`, `content.published`, `content.unpublished`, `content.archived`, `content.scheduled`, `content.schedule.cancelled` |
| Media | `media.uploaded`, `media.updated`, `media.deleted` |
| Configuration | `locale.*`, `menu.*`, `settings.updated`, `apiclient.*`, `webhook.*` |

Reads are not logged. The trail records state changes and security-relevant events only, so
it stays useful and bounded.

## 3. Actor model

- **User** — `actor_user_id` plus a snapshot `actor_label` (display name at write time). The
  snapshot keeps old rows readable after a rename or deletion.
- **API client** — `actor_api_client_id`; the label records the client name/public prefix.
- **System** — `actor_label = 'System'` for scheduled work (scheduler, retention, worker)
  and `anonymous` for an unauthenticated failure such as a bad login.

## 4. Redaction

`MetadataRedactor` walks maps and lists recursively before persistence:

- Keys matching `password`, `token`, `secret`, `authorization`, `cookie`, `credential`,
  `privateKey`, `accessKey` (case-insensitive, substring match) are dropped entirely.
- Depth, list size and string length are bounded; oversized values are truncated.
- Request/response bodies, full user objects and webhook payload bodies are never recorded.
- IP addresses are never stored raw: `ip_hash` is a keyed/salted SHA-256 (64 hex chars). The
  request id is recorded when the request context provides one.

## 5. Retention

`cms.activity.retention-days` (default 365) controls a scheduled prune that deletes rows
older than the cutoff in bounded batches. It never deletes a recent row, and it cannot block
normal writes. There is no public or admin delete endpoint.
