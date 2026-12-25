# Tracker Server — Location Synchronization Backend

Tracker Server is the Kotlin/Ktor backend of a personal location-tracking system. It accepts measured locations and device metadata from Android clients, persists them in PostgreSQL, and exposes device status and paginated location history to observer applications.

**Project status:** development prototype for controlled testing. Full system authentication, device-level authorization and verified end-to-end integration are planned work.

The v2 API is intended for a private network only. It has no authentication and must not be exposed to the public internet. Compose binds HTTP to localhost and the configured LAN address. Use a protected private network for real devices.

## Key features

- Versioned JSON HTTP API for device synchronization, device listing, location history, renaming and deletion.
- Transactional batch synchronization with per-point acknowledgements and explicit rejection reasons.
- Duplicate detection using stable point UUIDs, including conflicting duplicate handling.
- Device last-contact tracking, a server-computed online flag and deterministic device ordering.
- Cursor-based location history with timestamp/UUID ordering and dedicated PostgreSQL indexes.
- Six-calendar-month server-side location retention, with startup and scheduled cleanup.
- Database and required-schema health checks, request-size limits and structured error handling.

## System context

| Component | Responsibility |
| --- | --- |
| Tracker Android | Captures and persists measurements locally, then uploads them to the v2 synchronization API. |
| Tracker Server (this repository) | Receives batches, validates and persists data, and exposes device and history endpoints. |
| CareTrack | Android observer using the v2 device and history API; displays status, an embedded MapLibre map and paginated coordinate history, and supports device renaming and offline-device deletion through the UI. |

```mermaid
flowchart LR
    T[Tracker Android] -->|Location batches and device state| S[Tracker Server v2]
    S -->|Acknowledgements and rejections| T
    S <-->|SQL and transactions| DB[(PostgreSQL)]
    C[CareTrack Android] -->|Device and location queries| S
    S -->|Status and paginated location history| C
    C -->|Rename and delete requests| S
```

The Tracker and CareTrack clients both implement the current v2 API contract. CareTrack no longer requests tracking-mode changes or registers observer leases. Component-level tests are available; full end-to-end verification against an isolated v2 deployment remains planned work.

## Backend architecture

The server is organized into Ktor configuration modules and v2-specific HTTP, validation, persistence and retention logic. JDBC and HikariCP provide database access and connection pooling.

```mermaid
flowchart TD
    HTTP[HTTP requests] --> R[Ktor routing and request validation]
    R --> L[V2Logic: validation and ordering]
    R --> SR[SyncRepository: transactional writes]
    SR --> L
    R --> P[HikariCP / JDBC]
    SR --> P
    RET[Retention job] --> P
    P --> DB[(PostgreSQL 17)]
```

### Database design

- `devices` stores a stable device ID, original and optional custom names, last contact and battery level.
- `locations` stores UUID-identified measured positions, timestamps, optional accuracy and server receipt time.
- The device foreign key uses cascading deletion; dedicated indexes support history pagination and retention cleanup.

```mermaid
erDiagram
    DEVICES ||--o{ LOCATIONS : contains
    DEVICES {
        text device_id PK
        text default_name
        text custom_name
        timestamptz last_seen_at
        integer battery_level
    }
    LOCATIONS {
        uuid id PK
        text device_id FK
        double latitude
        double longitude
        real accuracy
        timestamptz measured_at
        timestamptz received_at
    }
```

The source of truth is [`v2-schema.sql`](src/main/resources/v2-schema.sql).

### Synchronization semantics

```mermaid
sequenceDiagram
    participant Client as Tracker Android
    participant API as Ktor v2 API
    participant PG as PostgreSQL
    Client->>API: Sync device state and location batch
    API->>PG: Begin transaction / update device / process points
    alt Transaction committed
        PG-->>API: Persisted results
        API-->>Client: Acknowledged IDs and rejected IDs
    else Database failure
        PG-->>API: Rollback
        API-->>Client: Failure, no confirmed delivery
    end
```

Successful responses acknowledge validated persisted points or identical points already stored. Per-point validation failures can coexist with valid points in a committed batch. Database failures roll back the transaction; retries should preserve the original point IDs and request values.

## Technology stack

| Area | Technology |
| --- | --- |
| Backend | Kotlin/JVM, JDK 21, Ktor 3.5.0, Netty |
| Data and persistence | PostgreSQL 17, JDBC, HikariCP, SQL |
| Serialization and logging | Kotlinx Serialization, SLF4J/Logback |
| Testing | Kotlin test, JUnit 5, Ktor test host, Testcontainers |
| Build and deployment | Gradle Kotlin DSL, multi-stage Docker build, Docker Compose, GitHub Actions |
| API exploration | Postman collection |

Dependency versions are maintained in [`gradle/libs.versions.toml`](gradle/libs.versions.toml) and the Ktor version catalog configured in [`settings.gradle.kts`](settings.gradle.kts).

## Build and run for development

Requirements: JDK 21, the checked-in Gradle wrapper, and PostgreSQL 17 for runtime or Docker for the Testcontainers integration suite.

```bash
./gradlew build
./gradlew buildFatJar
```

On Windows, use `gradlew.bat` in place of `./gradlew`.

For a local run, provision a **new, isolated PostgreSQL database** and apply the schema as described below. Configure `DB_URL`, `DB_USER` and `DB_PASSWORD` in the environment using your local test database connection details, then launch using:

```bash
./gradlew run
```

The Ktor configuration uses port 8080. Verify that the test server is reachable only within the intended private development environment before sending synthetic data. Do not run the existing deployment procedure against an unrelated host or reuse existing production volumes for a demonstration. The checked-in Compose configuration is deployment-specific and needs review before independent use.

Use the [Postman API collection](postman/Tracker-Server-v2.postman_collection.json) with an isolated test environment and synthetic data. The checked-in local environment file is deployment-specific; do not assume it points to your own test instance.

## Database initialization

For Compose, a fresh PostgreSQL volume automatically receives `src/main/resources/v2-schema.sql` on first initialization. For manual installation, create a new empty database and apply that script once, then set DB_URL, DB_USER and DB_PASSWORD. The schema creates `devices` and `locations` with no v2 prefixes. The server does not create or migrate schemas. Do not apply this file to a production database containing old data. The old Compose volume is not reset automatically.

Timestamps are ISO-8601 UTC instants with at most microsecond precision. The retention window is six calendar months in UTC, based on the time a location was measured. Cleanup runs at startup and daily. Devices without retained locations are omitted from the list but their names remain stored; an empty synchronization can register or update a device without making it visible in the list.

## API reference

`GET /health` returns 200 only when PostgreSQL is reachable and the required tables, columns, primary keys, cascade foreign key and named history/retention indexes exist; otherwise it returns 503. It does not validate every column type or index definition.

Request bodies for sync and rename are limited to 1 MiB; larger bodies return HTTP 413. `POST /api/v2/sync` accepts at most 500 locations:

```json
{"deviceId":"device-1","defaultName":"Phone","batteryLevel":80,"locations":[{"id":"4eec12be-6e13-4b68-a8bd-41a835a28731","latitude":0.0,"longitude":0.0,"accuracy":10.0,"measuredAt":"2026-11-24T12:00:00Z"}]}
```

An empty list sends device state alone. A successful response is `{"acknowledged":["..."],"rejected":{"...":"reason"}}`. Each UUID occurs in exactly one result, in canonical lowercase form. Identical repetitions within a batch are processed once; if any entries sharing a UUID differ, the entire UUID is rejected as `batch_id_conflict` and none of those entries is written. Identity comparison includes the submitted timestamp string and all point fields. Use canonical UUIDs when matching local records.

`acknowledged` confirms that the identical point was stored in this transaction or already existed at commit time; it may be removed from the local queue. An existing identical point is acknowledged even after it passes the six-month cutoff. If cleanup has already removed it, the server cannot establish prior storage without a separate receipt: it returns `expired`, and does not recreate history. `expired` means the point can never be accepted under retention and may be discarded locally. `id_conflict` and `batch_id_conflict` require resolving conflicting data, not automatic deletion of an unconfirmed point. `invalid_id`, `invalid_measured_at`, `invalid_timestamp_precision`, `invalid_coordinates`, and `invalid_accuracy` require correcting or explicitly discarding invalid local data. `future_timestamp` requires correcting the clock/data or retrying when the time is valid. `rejected` describes this attempt, and its reason determines whether a corrected or later retry is appropriate.

A non-success HTTP response, connection failure, or lost response confirms nothing: retain the batch and retry. Database errors roll back the whole transaction; per-point validation errors do not prevent valid points in the batch from committing. Battery may be null; null keeps the previous value.

### Device status and visibility

`GET /api/v2/trackers` returns devices with at least one location within the six-calendar-month retention window. Each entry includes `deviceId`, `name`, `batteryLevel`, `lastSeenAt`, `online` and `lastLocationAt`.

| Field or state | Meaning |
| --- | --- |
| `lastSeenAt` | Server-side time of the last committed synchronization (including an empty location batch); it is not a measurement timestamp. |
| `lastLocationAt` | Measurement timestamp of the newest retained location. |
| `online = true` | Last contact is within 25 minutes of the server clock, inclusive. |
| `online = false` | More than 25 minutes have elapsed since the last contact. |

A recent synchronization can upload older queued positions; `online` does not guarantee that the most recent coordinates are fresh or that the device is still connected at the instant of observation. V2 has no separate heartbeat endpoint, remote tracking-mode control or intermediate connection-lost status. A tracker that stops sending data becomes offline according to the last-contact timeout, not immediately. Health of the backend itself is a separate concern.

The list sorts online devices by case-insensitive name, then offline devices by descending latest location timestamp, with device ID as a deterministic tie-breaker.

### Location history, rename and delete

`GET /api/v2/trackers/{deviceId}/locations?limit=100&cursor=...` returns `locations` and `nextCursor`. The limit is 1–500; the default is 100. History is ordered newest first by measurement timestamp and UUID. Pass the returned cursor unchanged as a URL-encoded query parameter; a null cursor means no further page. Use `limit=1` for the latest measured point. The query returns an empty page when there are no retained locations for the requested device, including an unknown device. CareTrack implements a paginated coordinate list; route rendering and grouping consecutive positions are possible future enhancements.

`PATCH /api/v2/trackers/{deviceId}` accepts `{"name":"Home"}` and returns 200 on success. `DELETE /api/v2/trackers/{deviceId}` returns 204 and removes the device and all its locations. Both return 404 for unknown devices. The backend itself does not restrict deletion to offline devices; that restriction is currently in the Observer UI. Deletion is not a tracking block: a subsequent valid synchronization recreates the device with its supplied default name.

Because the API is unauthenticated, device IDs alone are not authorization credentials. Keep the service reachable only within a protected private test environment; never use a publicly accessible real-data endpoint as a portfolio demonstration.


## Project structure and tests

`src/main/kotlin/v2/Models.kt` defines the HTTP data models; `V2.kt` registers routes; `SyncRepository.kt` handles transactional synchronization; `V2Logic.kt` holds validation and ordering; `Retention.kt` handles scheduled cleanup. Database connectivity and health checks live in `config/Database.kt`, and request limits in `config/RequestBody.kt`.

Provision an empty PostgreSQL 17 database separately, then apply `src/main/resources/v2-schema.sql` exactly once using a PostgreSQL client connected to that new database. Set `DB_URL`, `DB_USER`, and `DB_PASSWORD` to that database before starting the application. Check `/health` for `UP` before sending test data. This script is for a new database, not migration of a v1 or earlier experimental v2 schema. Do not run it against an existing production database.

Run unit tests with `./gradlew test` and the PostgreSQL integration tests with `RUN_POSTGRES_INTEGRATION_TESTS=true ./gradlew test --tests 'com.stambulo.tracker.v2.*'` (in PowerShell, set `$env:RUN_POSTGRES_INTEGRATION_TESTS='true'` first). Testcontainers requires Docker and creates temporary PostgreSQL containers, not the Compose volume. Build with `./gradlew build`.

### Test coverage and CI

The test suite includes unit tests for validation, deduplication, ordering and error propagation, and PostgreSQL integration tests covering transaction rollback, concurrent device updates, stable pagination, rename/delete, retention, schema checks and request limits.

The current [PR CI workflow](.github/workflows/pr-ci.yml) runs `./gradlew test` on GitHub-hosted runners. It provisions PostgreSQL but does **not** set `RUN_POSTGRES_INTEGRATION_TESTS=true`; the opt-in Testcontainers suites are therefore skipped by that workflow. Run the integration command above separately until CI is updated.

### Deployment

The repository includes a multi-stage Dockerfile, Docker Compose and a private self-hosted deployment workflow. **Every push to `main`, including a documentation-only merge, triggers the existing deployment workflow.** Review this behavior before merging changes. Keep the self-hosted runner isolated from public or untrusted workflows.

For the prepared LarkBox deployment procedure and security prerequisites, see [DEPLOY-LARKBOX.md](DEPLOY-LARKBOX.md).

## Limitations and planned improvements

- Authentication, device-level authorization and data privacy controls.
- Safe, self-contained demo configuration using synthetic locations and no existing infrastructure.
- Full PostgreSQL integration-test execution in CI and separation of documentation changes from deployment triggers.
- End-to-end verification of the implemented Tracker and CareTrack v2 clients, including recovery after a backend restart and history pagination.
- Explicit database migration strategy and production operational readiness.

## About

Personal engineering project by Anatolie Stambulo, focused on Kotlin backend development, transactional persistence, API design, reliable client-server synchronization, testing and deployment automation.

No open-source license is currently specified in this repository.

