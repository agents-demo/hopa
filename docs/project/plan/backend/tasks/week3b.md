# Backend week 3, slice B: files, console, docs

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (or
> superpowers:subagent-driven-development) to implement this plan task-by-task.
> Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A 10 MB file travels PC to phone through the backend as ciphertext and
the phone's copy has the sender's hash; the console task page shows the span
timeline and every event kind, never a body.

**Architecture:** Blobs live in Postgres (`file_blobs.ciphertext bytea`) behind a
`BlobStore` port. The sender encrypts with `PayloadCipher.seal` (the same key and
primitive as `TaskDraft`) and the server stores opaque bytes; no name or plaintext
hash sits in the row. The two file routes are device-authenticated and
tenant-scoped like `/v1/traces`, with no signed URLs, and only the upload route
raises the 64 KiB HTTP cap via `receiveBytesBounded(25 MB)`.

**Tech Stack:** Kotlin 2.4.21, Ktor 3.6.1, Testcontainers (Postgres 16), OkHttp
(`OkHttpFileHttp`), the week-1 gateway and week-2 auth.

**Spec:** [`../week3.md`](../week3.md) §4–§6.

## Global Constraints

- Blobs live in Postgres behind a `BlobStore` port; week 6 may swap the port for
  object storage without touching routes or clients. Cap 25 MB, retention 24 h.
- The sender encrypts and the receiver verifies; the hash and the name travel
  inside the sealed body.
- No plaintext metadata in the row: `file_blobs` stores id, tenant, member, size,
  ciphertext, created and expiry; the console shows size and count only.
- The file route is device-authenticated and tenant-scoped; another household's
  id or an expired blob is `404`, and there are no signed URLs.
- Only the upload route raises the 64 KiB cap; every other route stays at
  `MAX_HTTP_BODY_BYTES`.
- Spec and handlers land in the same commit (`spec/openapi/backend.v1.yaml`), or
  CI's `check-openapi.py` is red.

## Review Focus

- One 10 MB round trip, PC to phone, over the real routes and Postgres: the
  receiver's hash equals the sender's and a `pg_dump` finds no plaintext marker.
- A foreign or expired fetch is `404`; an upload over 25 MB is `413`.
- The console task page shows the span timeline and event kinds, never a body.
- 25 MB through a free instance: the cap is the guard and the sweep keeps the
  1 GB Postgres from filling; if the instance struggles, the cap drops to 10 MB,
  not the store.

## Task 1: V11 and the port

- [x] `V11__task_files.sql` as [`../week3.md`](../week3.md) §6: `file_blobs`,
      both indexes, RLS enabled and forced, select/insert/delete only.
- [x] `BlobStore` with `put`, `open`, `sweepExpired`; no update method.
- [x] `PgBlobStore` using `db.tenant`.
- [x] **Prove:** `V11SchemaTest` (table, checks, policies, indexes) and
      `PgBlobStoreTest` (tenant isolation, expiry, no update grant).

## Task 2: Routes

- [x] `POST /v1/files` (upload ciphertext, `Content-Length` required; returns
      `{id, expiresAt}`; 413 over 25 MB).
- [x] `GET /v1/files/{id}` (download for the caller's tenant; 404 when expired
      or foreign).
- [x] `receiveBytesBounded(25 MB)` on the upload route only; the size cap and the
      tenant 404.
- [x] Both routes land in `spec/openapi/backend.v1.yaml` in the same commit.
- [x] **Prove:** `FileRoutesTest` (upload, download, cross-household 404, expired
      404, 26 MB 413, no token 401) and
      `python services/tools/checks/check-openapi.py` green in CI.

## Task 3: Client port

- [x] `FileHttp` + `OkHttpFileHttp` in `core/backend`, shared by Android and the
      sidecar; a fake for tests.
- [x] `postBytes(path, bytes): HttpAnswer` and `getBytes(path): HttpBytes?`
      carrying `HttpBytes(status, bytes)`.
- [x] **Prove:** `FileHttpTest` against the Ktor test host, and the fake used by
      the client tests below.

## Task 4: PC sends a file

- [x] Sidecar: pick a path (`WindowsPathSelector`), seal, upload, then send
      `task.create` with `{fileId, name, size, sha256}`.
- [x] **Prove:** `FileSendTest` — sealed body, no plaintext name on the wire,
      hash matches the file.

## Task 5: Phone receives a file (cut the share sheet first)

- [ ] Android: download, `PayloadCipher.open`, compare `sha256`, write to app
      files, then the share sheet via `FileProvider`.
- [ ] A hash mismatch deletes and answers `task.error`.
- [ ] **Prove:** `RemoteFileReceiveTest` (happy path, tampered ciphertext, hash
      mismatch) and one manual save on the device.

## Task 6: One 10 MB round trip, automated

- [x] `FileExitRunTest`: two harness devices, real Postgres, 10 MB of marker
      bytes, upload, download, decipher, hash equal.
- [x] A `pg_dump` scan finds no marker.
- [x] **Prove:** the test output and the dump scan, quoted in `B3-tasks.md`.

## Task 7: Console trace view

- [x] `/console/action/{taskId}` gains the span timeline from `TraceQuery` and
      the task's event kinds in sequence.
- [x] No body, no sealed blob.
- [x] **Prove:** `ConsoleTest` (spans render, no body) and the existing task page
      stays green.

## Task 8: Docs

- [x] Land the week file, both slices, `B3-tasks.md` (unticked), and the ripple
      in [`../week3.md`](../week3.md) §8.
- [x] **Prove:** `check-links` 0 broken, `plan-status` counts week 3.
