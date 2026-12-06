# Forma CMS — Media Operations Guide

> Phase 6. Metadata lives in PostgreSQL; bytes live on the filesystem under
> `MEDIA_ROOT`. The two stores are **not** one atomic transaction.

## 1. Configuration

| Property | Environment | Default | Meaning |
| --- | --- | --- | --- |
| `cms.storage.media-root` | `MEDIA_ROOT` | `./.data/media` | Managed filesystem root. Production should use an absolute path. |

| Property | Environment | Default | Meaning |
| --- | --- | --- | --- |
| `cms.media.max-upload-mb` | `CMS_MEDIA_MAX_UPLOAD_MB` | `25` | Fallback limit when the `settings.max_upload_mb` workspace setting cannot be read. The workspace setting wins when present. |
| `spring.servlet.multipart.max-file-size` | `CMS_MULTIPART_MAX_FILE_SIZE` | `25MB` | Servlet outer limit. Keep it at or above the workspace limit. |
| `spring.servlet.multipart.max-request-size` | `CMS_MULTIPART_MAX_REQUEST_SIZE` | `26MB` | Includes multipart overhead. |
| `cms.storage.public-base-url` | `CMS_MEDIA_PUBLIC_BASE_URL` | `/media` | Origin-relative path or absolute public base used in `MediaResponse.url`. |
| `cms.media.cleanup.enabled` | `CMS_MEDIA_CLEANUP_ENABLED` | `true` | Enables the scheduled cleanup. |
| `cms.media.cleanup.staging-retention` | `CMS_MEDIA_STAGING_RETENTION` | `PT24H` | Age before an abandoned staging file is removed. |
| `cms.media.cleanup.orphan-retention` | `CMS_MEDIA_ORPHAN_RETENTION` | `P7D` | Age before a final file with no active database row is removed. |
| `cms.media.cleanup.interval-ms` | `CMS_MEDIA_CLEANUP_INTERVAL_MS` | `21600000` (6 h) | Delay between cleanup runs. |

`MEDIA_ROOT` is absolutized and normalized at startup. It must not be inside the
application classpath or a directory that a static server exposes wholesale.

### Windows development example

```powershell
$env:MEDIA_ROOT = 'F:\Projects\CMS-Backend\.data\media'
$env:SPRING_PROFILES_ACTIVE = 'dev'
```

The repository's default is `./.data/media` (relative to the process working directory);
it is intentionally ignored by Git. Use an absolute path for anything shared or backed up.

### Linux production example

```bash
MEDIA_ROOT=/var/lib/forma/media
CMS_MEDIA_PUBLIC_BASE_URL=https://cms.example.test/media
```

## 2. Directory layout

```
$MEDIA_ROOT/
├── .staging/                  # in-progress uploads; never served
├── public/
│   └── yyyy/MM/<uuid>.<ext>   # Nginx alias target, explicit Public visibility only
└── private/
    └── yyyy/MM/<uuid>.<ext>   # authenticated /content endpoint only
```

- `storage_filename` is `UUID.randomUUID() + "." + canonicalExtension`.
- `relative_path` is stored without a leading slash, for example
  `public/2026/12/8b1e…png`; the database never contains an absolute path.
- The client filename is metadata only. It is sanitized, stored in
  `original_filename`, and never used to build a path.
- Public and private files with the same UUID would still be distinguishable by
  their subtrees; the UUID itself is unique.

## 3. Permissions and ownership

Run the backend as a dedicated service user (for example `forma`) and make it the owner
of `MEDIA_ROOT`. The web server needs read/traverse access only to `public/`.

```bash
sudo install -d -m 0750 -o forma -g forma /var/lib/forma/media
sudo install -d -m 0750 -o forma -g forma /var/lib/forma/media/public
sudo install -d -m 0700 -o forma -g forma /var/lib/forma/media/private
sudo install -d -m 0700 -o forma -g forma /var/lib/forma/media/.staging
sudo chmod 0755 /var/lib/forma/media/public
```

If Nginx runs as `www-data` and the service group is `forma`, either add `www-data` to
`forma` or grant the public subtree `0755`/`0644`. Do not grant Nginx read access to
`private/`. On Windows, give the service account full control and grant the Nginx
worker account read-only access to the `public` directory only.

Files are written through staging files and atomic moves where the filesystem supports
them. On POSIX filesystems the service sets public files to `0644` (web server can read)
and private files to `0600` (service user only); on Windows, ACL inheritance from the
service/deployment accounts applies. The service never executes uploaded content.

## 4. Nginx mapping

`deploy/nginx/forma.conf` is a reference, not a drop-in for an unknown domain or TLS
setup. Replace:

- `__DOMAIN__`
- `__BACKEND_UPSTREAM__` (default `127.0.0.1:8080`)
- `__MEDIA_ROOT__` (for example `/var/lib/forma/media`)
- TLS placeholders if TLS terminates in this Nginx.

Only this alias is public:

```nginx
location /media/ {
    alias /var/lib/forma/media/public/;
    autoindex off;
    add_header X-Content-Type-Options "nosniff" always;
}
```

There must be **no** `alias` or `root` pointing at `private/`. The application's
development mapping also maps only `public/`; private bytes are streamed by
`GET /api/v1/admin/media/{id}/content` after `media:read`.

The public URL is either `/media/yyyy/MM/<uuid>.<ext>` or
`<cms.storage.public-base-url>/yyyy/MM/<uuid>.<ext>`. It is returned only for Public,
non-deleted assets. A public URL does not grant access to a Private asset: changing
visibility moves the file before the URL is returned.

## 5. Upload limits and rejection behavior

The effective limit is:

1. the servlet multipart outer limit, then
2. `settings.max_upload_mb` when it can be read, otherwise
3. `cms.media.max-upload-mb`.

An oversized request answers `413 PAYLOAD_TOO_LARGE` in the standard error envelope.
The service checks the declared size before staging and also counts bytes while
streaming, so a lying `Content-Length` cannot exceed the limit. A rejected upload leaves
no metadata row and its staging/final file is removed.

## 6. Supported type matrix

Detection reads the file content. Extension and declared MIME must agree with it;
`application/octet-stream` and an empty MIME are treated as “not declared”.

| Extension | Kind | Detected MIME | Signature |
| --- | --- | --- | --- |
| `jpg`, `jpeg` | Image | `image/jpeg` | `FF D8 FF` |
| `png` | Image | `image/png` | PNG signature |
| `gif` | Image | `image/gif` | `GIF87a` / `GIF89a` |
| `webp` | Image | `image/webp` | `RIFF….WEBP` + VP8/VP8L/VP8X dimensions |
| `pdf` | Document | `application/pdf` | `%PDF-` |
| `docx` | Document | `application/vnd.openxmlformats-officedocument.wordprocessingml.document` | OOXML ZIP with `[Content_Types].xml` + `word/` |
| `xlsx` | Document | `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` | OOXML ZIP with `xl/` |
| `pptx` | Document | `application/vnd.openxmlformats-officedocument.presentationml.presentation` | OOXML ZIP with `ppt/` |
| `txt` | Document | `text/plain` | UTF-8 text, no NUL/control/HTML/XML/SVG prologue |
| `csv` | Document | `text/csv` | UTF-8 text, no NUL/control/HTML/XML/SVG prologue |
| `mp3` | Audio | `audio/mpeg` | ID3 or MPEG frame sync |
| `wav` | Audio | `audio/wav` | `RIFF….WAVE` |
| `m4a` | Audio | `audio/mp4` | `ftyp` with `M4A`/`M4B` brand |
| `mp4` | Video | `video/mp4` | `ftyp` with an ISO/MP4 video brand |
| `webm` | Video | `video/webm` | EBML header containing `webm` |

Rejected: SVG, HTML, XML, archives other than the OOXML documents above, macro-enabled
Office files (`vbaProject.bin`), executables, empty files, truncated/malformed files,
extension/content mismatches and spoofed MIME types. Images must expose valid dimensions.
The canonical stored extension may differ from the uploaded spelling (`jpeg` is stored
as `.jpg`).

## 7. Replacement and deletion

### Replacement

`POST /api/v1/admin/media/{id}/replace` stages and validates the new file, writes it to
a new generated path, and updates metadata/checksum in one database transaction. The old
file is deleted only after the transaction commits. If the update fails, the new file is
deleted and the old one remains. The asset UUID is preserved, so entry references stay
valid. A crash after commit but before old-file deletion leaves an old file for cleanup;
the database already points at the new file.

### Delete

- No references: soft-delete the metadata, then remove the file after commit.
- Draft references: `409 MEDIA_IN_USE` with the referencing entries.
- Published references (including `published_data`): always `409 MEDIA_IN_USE`, even
  with `?force=true`.
- Forced draft cleanup requires `media:manage`, removes only draft JSONB values and their
  `entry_media_refs` rows, and leaves immutable `entry_versions` snapshots untouched.
  The forced action is emitted to the security/audit logger; persistent activity logs
  arrive in Phase 8.

A failed file deletion after a committed soft delete leaves an orphan file; the cleanup
job removes it after the orphan retention threshold. This is the documented crash window:
filesystem and database writes are compensated, not atomic.

## 8. Cleanup behavior

The scheduled job (`cms.media.cleanup.enabled`) only:

1. removes `.staging` files older than `staging-retention`;
2. removes final files under `public/` or `private/` that are older than
   `orphan-retention` and have **no active metadata row**;
3. logs active metadata rows whose files are missing.

It never deletes a file merely because no entry references it: an uploaded asset may be
intentionally unused. It never walks outside `MEDIA_ROOT` and does not treat symlinks as
managed files.

Run a manual cleanup only through the scheduled service/API of your deployment (or a
short operational job that calls `MediaCleanupService.cleanup(Instant.now())`); do not
write an ad-hoc `find` that deletes unreferenced files.

## 9. Backup and restore

Back up **both** stores from the same point in time:

1. PostgreSQL logical dump (`pg_dump`) or a consistent volume snapshot;
2. the complete `MEDIA_ROOT` tree (including `.staging` only if you need in-flight
   uploads; normally omit it).

Restoring the database without the matching media files leaves metadata rows whose bytes
are missing; restoring files without the database leaves orphan files. Neither condition
is silently repaired by a normal application start. After a restore:

- verify a sample of public and private assets through metadata and `/content`;
- run cleanup only after confirming the restore is complete;
- never delete files merely because a restored database has no row until you have
  confirmed the restore point.

A consistent snapshot of both stores is required for a meaningful recovery point.

## 10. Interrupted-upload recovery

An interrupted upload can leave:

- a `.staging/upload-*.tmp` file — removed after the staging retention;
- a final file with no metadata row (crash between move and commit) — removed after the
  orphan retention;
- a metadata row whose file is missing (storage loss/manual deletion) — logged by
  cleanup, never auto-deleted.

If an asset's bytes are missing, restore the file from backup or soft-delete the asset
after checking entry usage. Do not insert a new row with the same UUID/path unless you
have verified the checksum and references.

## 11. Operational checks

- `GET /api/v1/admin/media/{id}/content` requires `media:read`; private bytes are never
  served by Nginx.
- Public files are readable without an admin session only through the public subtree.
- `MediaResponse.url` is `null` for Private and soft-deleted assets.
- The application never returns an absolute filesystem path.
- Health/readiness does not verify every media file; use the cleanup log's
  `media_file_missing` warning and a periodic sample check.
