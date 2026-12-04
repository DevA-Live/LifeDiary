# Schedule Sync — implemented P2 supplement (2026-11-28)

## Scope and compatibility

The new `/api/v2/sync` endpoints operate on an account-owned UUID schedule store. Existing numeric `/api/v2/schedules`, device SQLite tables, timetable models, and existing authentication contracts are unchanged. Existing records are **not** imported automatically. Android drawer → 계정 일정 동기화, iOS account tab → 동기화, Web → Calendar access this new shared store. Existing legacy calendar screens do not silently switch storage.

This is a minimal schedule-only completion of P2-0. Timetable, Diary Draft/Revision, AI provenance, and other domain sync contracts remain proposals. The `schedule.schema.json` field semantics are retained; live sync wraps those fields as `{id, revision, deleted, payload}` (payload excludes id/revision and is null for a tombstone). This envelope and the single-operation push below supplement the earlier generic operation proposal; they do not change existing endpoints.

## Wire contract

All routes require the existing authenticated HTTPS account session. The server takes the owner from the principal, never a request owner ID.

- `POST /api/v2/sync/push`: `{operationId, entityType:"SCHEDULE", entityId, action, baseRevision, payload}`.
- action: CREATE / UPDATE / DELETE. Both IDs are canonical lowercase UUIDs. CREATE requires explicit null baseRevision; UPDATE/DELETE use the received positive decimal revision string. DELETE requires explicit null payload.
- payload: title, timeType, date, endDateExclusive, startAt, endAt, zoneId, category, status, memo, location, notificationEnabled. Nullable keys must still be present.
- TIMED uses UTC instants plus zoneId; DATE_ONLY uses date; ALL_DAY uses an exclusive ending date. See schedule schema for enums and field limits.
- success: `{operationId, record:{id,revision,deleted,payload}, cursor}`.
- `GET /api/v2/sync/pull?cursor=0`: `{records:[...],cursor}`. Returns latest states changed since the cursor, including tombstones. Initial/full pull uses 0. This is not a full revision history API.
- `GET /api/v2/sync/operations/{operationId}` returns the authenticated account's saved successful receipt, or 404.
- Web sends `X-Expected-Account` on sync requests. This is a safety assertion compared with the principal, **not** an ownership source. Mismatch returns 401 to prevent a cookie-account switch race.

An account-row pessimistic lock serializes writes and pull snapshots. A per-account clock supplies ordered revisions. Entity change and successful operation receipt commit in the same transaction. Identical retry returns the original receipt; altered payload under the same operation ID returns 409. A stale revision returns 409, a foreign resource 404, and modification/recreation of a tombstone 410. Invalid input returns 400. A cursor ahead of a fresh isolated DB returns 409 and clients perform a full pull without discarding their outbox.

## Storage and conflict policy

H2-only additions: `sync_schedules`, `sync_clocks`, `sync_receipts`. No production MySQL migration was created or executed. W1's isolated-memory-DB startup guard remains active.

Each client durably saves the outbox before sending. Lost responses keep the exact operation ID and payload for retry. Push receipts never advance the pull cursor, which would skip other clients' changes. An older replay receipt cannot replace a newer known local record/tombstone.

- Web: origin + authenticated account localStorage namespace; Web Locks allow one editor tab per account and prevent outbox overwrite. A second tab explains that the first editor must close. Storage failures do not acknowledge unsaved state.
- Android: private app files, AtomicFile per HTTPS origin + verified account; refresh token encrypted with Android Keystore AES/GCM, access token in memory. Original LocalStore SQLite is untouched.
- iOS: account/origin namespace hashed to an Application Support file; atomic file writes and data protection; existing Keychain/API session used. Original LocalDatabase is untouched.

Conflicts preserve the local operation and load current server state. User chooses server version (explicitly discards that local operation) or retries local values against the current revision with a new operation ID. Deleted resources cannot be automatically resurrected. One pending operation per entity prevents edits to an operation that may already have reached the server.

Reconnect, foreground/resume, and explicit refresh trigger synchronization while the account workspace is open. Logout preserves per-account outboxes. Network loss does not permit signing into a new account. Cold-start offline authentication and background/closed-app sync are not implemented. This phase retains receipts/tombstones indefinitely; pagination, retention and account-erasure processing must be defined before production rollout.

## Current UI limits and remaining work

All three new workspaces support date-only create, list, title/memo edits, and delete. Existing TIMED/ALL_DAY payloads are preserved when editing their text; full time-range editors are not implemented in these new screens. They do not schedule local reminders yet. The former local calendars continue to support their original functionality.

Server APIs support the three time types, but neither that fact nor protocol simulation proves native device integration. iOS has not been compiled or run on Windows. New Android transport/outbox has been compiled; existing JVM tests are regression evidence, not device sync evidence. Physical Android ↔ Web ↔ iOS round-trip QA remains necessary.

## Manual QA (synthetic accounts only)

1. Start the isolated QA Backend and QA Web with LifeDiaryManage.cmd. H2 is temporary: stopping the QA Backend discards its synthetic server data.
2. Register an `@example.test` account in Web, retrieve its VERIFY token through the QA Mail menu, verify and sign in. Never use a real password/account in this environment.
3. Open the new Android account-sync workspace with the same HTTPS Backend origin and account. Use the `.qa` APK only. Install the short-lived QA certificate explicitly on the test device; only the QA variant trusts user-installed roots. Release/debug auth still requires ordinary trusted HTTPS.
4. The test server binds loopback. An Android emulator can use `https://10.0.2.2:<port>`; a USB test device needs an explicit adb reverse mapping and localhost. A Mac/iPhone cannot directly reach this Windows loopback server. Run the equivalent isolated HTTPS server on the Mac or separately approve a secured test transport. Do not disable certificate verification or expose the server publicly.
5. Create in Android → Web refresh → iOS edit → Android refresh. Then create in iOS → Android refresh → Web delete → iOS refresh. Verify IDs, text and deletion agree.
6. Disconnect one client after loading its account, edit/save, reconnect and sync. Verify its queued operation disappears only after success. Restart after a lost response and confirm no duplicate.
7. Open the same record on two platforms, save different edits. Verify conflict, retained local content, and explicit resolution. Delete remotely while an offline edit is pending; verify no resurrection.
8. Sign into account B. A's cached rows/outbox must not appear. Server-side ID substitution must yield 404. Return to A and confirm its outbox remains.
9. On Mac, build/run the SwiftUI target and validate the above flows before treating iOS as verified.
