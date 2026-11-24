# Tracker server v2

The v2 API is intended for a private network only. It has no authentication and must not be exposed to the public internet. Compose binds HTTP to localhost and the configured LAN address. Use a protected private network for real devices.

## Clean database

For Compose, a fresh PostgreSQL volume automatically receives `src/main/resources/v2-schema.sql` on first initialization. For manual installation, create a new empty database and apply that script once, then set DB_URL, DB_USER and DB_PASSWORD. The schema creates `devices` and `locations` with no v2 prefixes. The server does not create or migrate schemas. Do not apply this file to a production database containing old data. The old Compose volume is not reset automatically.

Timestamps are ISO-8601 UTC instants with at most microsecond precision. The retention window is six calendar months in UTC. Cleanup runs at startup and daily. Devices without retained locations are omitted from the list but their names remain stored.

## API

`GET /health` returns 200 only when PostgreSQL is reachable and the required tables, columns, primary keys, cascade foreign key and named history/retention indexes exist; otherwise it returns 503. It does not validate every column type or index definition.

Request bodies for sync and rename are limited to 1 MiB; larger bodies return HTTP 413. `POST /api/v2/sync` accepts at most 500 locations:

```json
{"deviceId":"device-1","defaultName":"Phone","batteryLevel":80,"locations":[{"id":"4eec12be-6e13-4b68-a8bd-41a835a28731","latitude":47.0,"longitude":28.8,"accuracy":10.0,"measuredAt":"2026-11-24T12:00:00Z"}]}
```

An empty list sends device state alone. A successful response is `{"acknowledged":["..."],"rejected":{"...":"reason"}}`. Each UUID occurs in exactly one result, in canonical lowercase form. Identical repetitions within a batch are processed once; if any entries sharing a UUID differ, the entire UUID is rejected as `batch_id_conflict` and none of those entries is written. Identity comparison includes the submitted timestamp string and all point fields. Use canonical UUIDs when matching local records.

`acknowledged` confirms that the identical point was stored in this transaction or already existed at commit time; it may be removed from the local queue. An existing identical point is acknowledged even after it passes the six-month cutoff. If cleanup has already removed it, the server cannot establish prior storage without a separate receipt: it returns `expired`, and does not recreate history. `expired` means the point can never be accepted under retention and may be discarded locally. `id_conflict` and `batch_id_conflict` require resolving conflicting data, not automatic deletion of an unconfirmed point. `invalid_id`, `invalid_measured_at`, `invalid_timestamp_precision`, `invalid_coordinates`, and `invalid_accuracy` require correcting or explicitly discarding invalid local data. `future_timestamp` requires correcting the clock/data or retrying when the time is valid. `rejected` describes this attempt, and its reason determines whether a corrected or later retry is appropriate.

A non-success HTTP response, connection failure, or lost response confirms nothing: retain the batch and retry. Database errors roll back the whole transaction; per-point validation errors do not prevent valid points in the batch from committing. Battery may be null; null keeps the previous value.
`GET /api/v2/trackers` returns devices with locations, online first sorted by name, then offline by latest location. `GET /api/v2/trackers/{deviceId}/locations?limit=100&cursor=...` returns `locations` and `nextCursor` (URL-encode the cursor). The limit is 1–500. History is newest first and uses a stable timestamp/UUID cursor. Group consecutive positions in CareTrack, carrying a group over page boundaries.

`PATCH /api/v2/trackers/{deviceId}` accepts `{"name":"Home"}`. `DELETE /api/v2/trackers/{deviceId}` removes the device and all its locations; its next sync creates it again with the supplied default name. Both return 404 for unknown devices.


## Project structure and tests

`src/main/kotlin/v2/Models.kt` defines the HTTP data models; `V2.kt` registers routes; `SyncRepository.kt` handles transactional synchronization; `V2Logic.kt` holds validation and ordering; `Retention.kt` handles scheduled cleanup. Database connectivity and health checks live in `config/Database.kt`, and request limits in `config/RequestBody.kt`.

Provision an empty PostgreSQL 17 database separately, then apply `src/main/resources/v2-schema.sql` exactly once using a PostgreSQL client connected to that new database. Set `DB_URL`, `DB_USER`, and `DB_PASSWORD` to that database before starting the application. Check `/health` for `UP` before sending test data. This script is for a new database, not migration of a v1 or earlier experimental v2 schema. Do not run it against an existing production database.

Run unit tests with `./gradlew test` and the PostgreSQL integration tests with `RUN_POSTGRES_INTEGRATION_TESTS=true ./gradlew test --tests 'com.stambulo.tracker.v2.*'` (in PowerShell, set `$env:RUN_POSTGRES_INTEGRATION_TESTS='true'` first). Testcontainers requires Docker and creates temporary PostgreSQL containers, not the Compose volume. Build with `./gradlew build`.

For the prepared LarkBox deployment procedure and security prerequisites, see [DEPLOY-LARKBOX.md](DEPLOY-LARKBOX.md).

