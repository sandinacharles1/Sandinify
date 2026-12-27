# Sandinify [![Sandinify Tests CI](https://github.com/sandinacharles1/Sandinify/actions/workflows/ci.yml/badge.svg)](https://github.com/sandinacharles1/Sandinify/actions/workflows/ci.yml)

**Sandinify** is a distributed audio streaming and media processing full-stack app for independent artists, built with **Java (Spring Boot)**, **Python**, **PostgreSQL**, **Redis**, **AWS S3**, and **Kubernetes**. It ingests raw audio files, transcodes them asynchronously into multi-bitrate HLS (HTTP Live Streaming) chunks via an FFmpeg worker pipeline, and serves authenticated streams with client-side throughput adaptation.

The system is instrumented with **OpenTelemetry** and **Jaeger** for distributed tracing, benchmarked with **k6** across multi-pod Kubernetes replicas, and protected by an atomic Redis/Lua token-bucket rate limiter. The frontend is deployed on Netlify and the API, PostgreSQL, and Redis run on Railway ([live demo](https://sandinify.netlify.app/)). **A video demo is below:**

https://github.com/user-attachments/assets/c6cb724d-ea82-4416-a7b3-58722d5ab059

This website is primarily for the use of independent artists who own the work they are publishing.

**For emphasis on  system design decisions regarding the streaming service, recently played history, & concurrent playlist management, access my system design notebook ([here](https://github.com/sandinacharles1/system-design-notebook/blob/main/README.md))**

---

# Table of Contents
- [System Diagram](#system-diagram)
  - [Full System](#full-system)
  - [Notable System Design Choices](#notable-system-design-choices)
- [Sandinify User Authentication Section](#sandinify-user-authentication-section)
- [Core Capabilities](#core-capabilities)
- [Tech Stack](#tech-stack)
- [API Endpoints](#api-endpoints)
- [System Architecture](#system-architecture)
- [Project Structure](#project-structure)
- [Design Decisions](#design-decisions)
  - [Distributed Rate Limiter (Token Bucket)](#distributed-rate-limiter-token-bucket)
  - [Split-State Authentication](#split-state-authentication)
  - [Playlist Ordering, Concurrency, and Collaboration](#playlist-ordering-concurrency-and-collaboration)
  - [Recently Played (Outbox + Redis)](#recently-played-outbox--redis)
  - [Playlist Read Cache](#playlist-read-cache)
- [Testing & Continuous Integration](#testing--continuous-integration)
  - [Integration & Unit Test Suites](#integration--unit-test-suites)
  - [GitHub Actions Pipeline (`.github/workflows/ci.yml`)](#github-actions-pipeline-githubworkflowsciyml)
- [Load Testing & Distributed Tracing](#load-testing--distributed-tracing)
  - [Single-Instance Baseline Results](#single-instance-baseline-results)
- [Getting Started](#getting-started)
  - [Prerequisites](#prerequisites)
  - [1. Start Backend Stack (Spring Boot, PostgreSQL, Redis)](#1-start-backend-stack-spring-boot-postgresql-redis)
  - [2. Run Backend Tests](#2-run-backend-tests)
  - [3. Run Frontend Client](#3-run-frontend-client)
  - [4. Execute Load Tests](#4-execute-load-tests)
- [Live Deployment](#live-deployment)
  - [How It Was Set Up](#how-it-was-set-up)
  - [Deployment Post-Mortem](#deployment-post-mortem)
- [Multi-Instance Kubernetes Deployment & Benchmarks](#multi-instance-kubernetes-deployment--benchmarks)
  - [Request Flow Architecture](#request-flow-architecture)
  - [Infrastructure & Deployment Architecture](#infrastructure--deployment-architecture)
  - [Database Connection Pooling & Concurrency (HikariCP)](#database-connection-pooling--concurrency-hikaricp)
  - [Multi-Pod Load-Testing Benchmarks](#multi-pod-load-testing-benchmarks)
  - [Distributed Tracing & Bottleneck Isolation (OpenTelemetry)](#distributed-tracing--bottleneck-isolation-opentelemetry)
  - [Production Readiness Post-Mortems](#production-readiness-post-mortems)
- [Song Upload System Design](#song-upload-system-design)
  - [Upload](#upload)
  - [Processing](#processing)
  - [Recovery](#recovery)
  - [Data Model & Storage Layout](#data-model--storage-layout)
  - [Asynchronous Upload Flow](#asynchronous-upload-flow)
  - [Background Transcoding Worker (Python + FFmpeg)](#background-transcoding-worker-python--ffmpeg)
  - [Upload Verification, Post-Mortems & Known Limitations](#upload-verification-post-mortems--known-limitations)
- [Song Retrieval System Design](#song-retrieval-system-design)
  - [Song Streaming & Adaptive HLS Design](#song-streaming--adaptive-hls-design)
  - [Authenticated HLS Byte Proxy (`GET /api/songs/{songId}/hls/{*assetPath}`)](#authenticated-hls-byte-proxy-get-apisongssongidhlsassetpath)
  - [Client-Side Throughput & Buffer Adaptation (`AdaptivePlayer.jsx`, `adaptivePlayback.js`)](#client-side-throughput--buffer-adaptation-adaptiveplayerjsx-adaptiveplaybackjs)
- [Playlist Management: Design, Implementation & Post-Mortem](#playlist-management-design-implementation--post-mortem)
  - [Opening a Playlist](#opening-a-playlist)
  - [Playlist Database](#playlist-database)
  - [Concurrent Writes](#concurrent-writes)
  - [Track Reordering (Fractional Indexing)](#track-reordering-fractional-indexing)
  - [Live Updates Retrieval](#live-updates-retrieval)
  - [Scope and Product Decisions](#scope-and-product-decisions)
  - [Relational Data Model](#relational-data-model)
  - [Edit and Reorder Request Lifecycle](#edit-and-reorder-request-lifecycle)
  - [Collaborative Updates with SSE](#collaborative-updates-with-sse)
  - [Implementation Post-Mortem and Debugging Timeline](#implementation-post-mortem-and-debugging-timeline)
  - [Verification, Limitations, and Summary](#verification-limitations-and-summary)
- [Roadmap](#roadmap)

## System Diagram
### Full System
<img width="6556" height="6204" alt="Sandinify full system diagram" src="https://github.com/user-attachments/assets/46b6edac-ae46-4d99-809e-5c9f2da7d0b7" />

### Notable System Design Choices
<img width="3765" height="5156" alt="Sandinify notable design choices" src="https://github.com/user-attachments/assets/aeceba7b-2a4b-44a3-b5c5-29e12bb9558e" />

## Sandinify User Authentication Section
![User Authentication Diagram](assets/User_Auth_Diagram.png)

A Spring Boot backend engineered with production scalability and observability practices: a Redis/Lua distributed rate limiter, stateless JWT access tokens paired with revocable hashed refresh tokens, integration testing in CI, and k6 load testing with OpenTelemetry distributed tracing.

---

## Core Capabilities
- **User Identity & Session Management:** Account registration, authentication, and protected `/api/me` identity resolution.
- **Split-State Token Auth:** Short-lived HMAC-SHA256 JWT access tokens (15m TTL) paired with database-backed, SHA-hashed revocable refresh tokens.
- **Distributed Rate Limiting:** Atomic token-bucket algorithm executed via Lua scripting in Redis, enforced at the servlet filter layer.
- **Asynchronous Audio Transcoding:** Decoupled Python/FFmpeg worker pipeline consuming jobs via Redis `BRPOPLPUSH` with job leases, a stale-job sweeper, bounded retries, and dead-letter routing.
- **Authenticated Adaptive HLS Streaming:** Byte-streaming Java proxy serving multi-bitrate `.m3u8` playlists and `.ts` chunks from private AWS S3 storage to an EWMA-driven `hls.js` client.
- **Collaborative Playlist Management:** Private, owner-created playlists with invited editors, version-checked track mutations, sparse ordering ranks, idempotent retries, and SSE change notifications.
- **Recently Played History:** A transactional outbox records listens in PostgreSQL; reads are served from a Redis sorted set with PostgreSQL fallback.
- **End-to-End Observability:** OpenTelemetry JVM instrumentation exporting distributed traces to Jaeger across Kubernetes replicas.
- **Containerized & Deployed:** Single-command local stack via Docker Compose, multi-replica benchmarking on `kind` + NGINX Ingress, and a live split deployment on Netlify + Railway.

---

## Tech Stack

| Area | Tools |
| :--- | :--- |
| **Backend API** | Java 25, Spring Boot, Spring Data JPA, Flyway |
| **Media Worker** | Python, FFmpeg / ffprobe, `boto3`, `psycopg` |
| **Database** | PostgreSQL 16, HikariCP |
| **Cache & Message Broker** | Redis, Lua |
| **Object Storage** | AWS S3 (Private Bucket) |
| **Auth & Cryptography** | JWT (`HMAC-SHA256`), Argon2id, SHA-256 refresh tokens |
| **Testing & CI** | JUnit 5, MockMvc, Mockito, Python `unittest`, `node:test`, GitHub Actions |
| **Load Testing & Observability** | Grafana k6, OpenTelemetry Java Agent, Jaeger v2 |
| **Infrastructure** | Docker, Docker Compose, Kubernetes (`kind`), F5 NGINX Ingress, Netlify, Railway |

---

## API Endpoints

| Method | Endpoint | Description | Success | Errors |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/signup` | Register a new account and issue token pair | `201` | `400` blank fields, `409` username taken |
| `POST` | `/api/login` | Authenticate credentials and issue token pair | `200` | `401` invalid credentials |
| `GET` | `/api/me` | Resolve current authenticated user | `200` | `401` invalid or expired token |
| `POST` | `/api/refresh` | Exchange valid refresh token for new access token | `200` | `401` session expired or revoked |
| `POST` | `/api/logout` | Invalidate active refresh token in database | `200` | `401` invalid token |
| `POST` | `/api/songs/upload` | Ingest audio file, store in S3, enqueue transcoding job | `201` | `400` invalid payload, `503` queue unavailable |
| `GET` | `/api/songs` | List catalog metadata ordered newest-first | `200` | `401` unauthorized |
| `GET` | `/api/songs/{id}/hls/{*path}` | Stream authenticated HLS playlists and chunks from S3 | `200` | `400` invalid path, `404` missing object, `502` S3 error |
| `GET` | `/api/users/{userId}/recently-played` | List up to 50 recently played songs (`userId` may be `me`) | `200` | `404` another user |
| `POST` | `/api/users/{userId}/recently-played` | Record a listen with `eventId` and `songId` | `202` | `404` missing song, `409` song not ready or reused event ID |
| `DELETE` | `/api/users/{userId}/recently-played/{trackId}` | Remove a song from history | `202` | `404` missing song |
| `GET` | `/api/users/{userId}/recently-played/events` | Subscribe to history changes (SSE) | `200` | `404` another user |
| `GET` | `/api/playlists` | List playlists owned by or shared with the caller | `200` | `401` unauthorized |
| `POST` | `/api/playlists` | Create a private playlist with `{"title":"..."}` | `201` | `400` invalid title |
| `GET` | `/api/playlists/{id}` | Read playlist metadata, ordered tracks, and collaborators | `200` | `404` not visible to caller |
| `DELETE` | `/api/playlists/{id}` | Delete an owned playlist | `200` | `403` not owner, `404` not visible |
| `POST` | `/api/playlists/{id}/collaborators` | Invite an existing user by username | `200` | `400` invalid invite, `403` not owner, `404` user/playlist missing |
| `DELETE` | `/api/playlists/{id}/collaborators/{username}` | Remove an invited editor | `200` | `403` not owner, `404` invite/playlist missing |
| `POST` | `/api/playlists/{id}/tracks` | Add a song using `songId` and `expectedVersion` | `200` | `404` missing song/playlist, `409` duplicate or stale version |
| `DELETE` | `/api/playlists/{id}/tracks/{songId}` | Remove a track using `expectedVersion` | `200` | `404` missing track/playlist, `409` stale version |
| `PUT` | `/api/playlists/{id}/tracks/{songId}/position` | Move a track to a zero-based `position` using `expectedVersion` | `200` | `400` invalid position, `404` missing track/playlist, `409` stale version |
| `GET` | `/api/playlists/{id}/events` | Subscribe to authenticated Server-Sent Events | `200` | `404` not visible to caller |

*All endpoints return `429 Too Many Requests` when client token buckets are exhausted.*
*Track add/remove/move calls also require an `Idempotency-Key` header. Only owners can delete playlists or manage collaborators; invited users can read and edit tracks.*

---

## System Architecture
```text
Client Request
   │
   ▼
RateLimitFilter ────▶ RateLimiterService ────▶ Redis (Atomic Lua Token Bucket)
   │
   ▼
JwtAuthFilter (Stateless HMAC-SHA256 verification on protected routes)
   │
   ├──▶ AuthController ────▶ Auth Services ────▶ Repositories ────▶ PostgreSQL
   │
   ├──▶ SongUploadController ────▶ S3StorageService + SongRepository ────▶ AWS S3 + PostgreSQL
   │                                    │
   │                                    ▼
   │                             Redis Queue (FIFO) ────▶ Python FFmpeg Worker ────▶ S3 (HLS Chunks)
   │
   ├──▶ RecentlyPlayedController ──▶ PostgreSQL outbox ──▶ Processor ──▶ PostgreSQL + Redis sorted set
   │
   └──▶ PlaylistController ────▶ PlaylistService + Repositories ────▶ PostgreSQL
                   │
                   └──▶ PlaylistEventHub ────▶ Redis Pub/Sub ────▶ SSE subscribers on every API instance
```

---

## Project Structure

| File | Purpose |
| :--- | :--- |
| `RateLimiterService.java` | Executes atomic token-bucket refill and consumption via Lua in Redis |
| `RateLimitFilter.java` | Servlet filter enforcing IP-based rate limits prior to authentication |
| `auth/api/AuthController.java` | REST controller handling signup, login, session refresh, and logout |
| `songs/api/SongUploadController.java` | Handles multipart ingestion, metadata persistence, and authenticated HLS byte proxying |
| `songs/Song.java` / `songs/SongRepository.java` | JPA entity and repository tracking track state (`PENDING` → `PROCESSING` → `READY`) |
| `songs/RecentlyPlayed*.java` | Listen history: outbox, background processor, Redis cache, and SSE updates |
| `playlists/events/PlaylistCache.java` | Redis cache of playlist details (30-minute TTL) |
| `playlists/api/` | Authenticated playlist REST endpoints and playlist-specific exception mapping |
| `playlists/service/` | Playlist access rules, optimistic concurrency, idempotency, and sparse rank generation |
| `playlists/model/` | Normalized JPA entities and composite keys for playlist metadata, tracks, collaborators, and edit requests |
| `playlists/repository/` | Spring Data JPA queries for visible playlists and ordered track membership |
| `playlists/events/` | Redis Pub/Sub configuration and per-client SSE delivery, heartbeat, and access revalidation |
| `resources/db/migration/V4__create_playlists.sql` | Relational playlist, track, collaborator, and idempotent-edit schema |
| `frontend/src/song_upload/api/playlistApi.js` | Authenticated browser API client with one stale-version retry and SSE stream parsing |
| `frontend/src/song_upload/home_page/Homepage.jsx` / `Sidebar.jsx` | Playlist list, creation, track management, collaborator controls, and live refresh UI |
| `User.java` / `UserRepository.java` | JPA entity and repository for user credentials |
| `RefreshToken*.java` | Persistence, hashing, validation, and revocation lifecycle for refresh tokens |
| `JwtService.java` / `JwtAuthFilter.java` | Generates and verifies signed `HS256` JWT access tokens |
| `backend/transcoding_worker/main.py` | Python worker probing source bitrates and transcoding adaptive HLS tiers via FFmpeg |
| `SandinifyApplicationTests.java` | Full-stack `MockMvc` integration test suite |
| `loadtest.js` | Parameterized k6 load-testing suite |

---

## Design Decisions

### Distributed Rate Limiter (Token Bucket)
Each client IP maps to a token bucket storing two values: remaining tokens and last refill timestamp. Refills are calculated lazily on request arrival, eliminating background timer overhead. Requests on an empty bucket fail fast with `429`.

* **Why Token Bucket:** Accommodates legitimate traffic bursts up to bucket capacity while enforcing a strict long-term average rate, avoiding the boundary-spike flaws of fixed-window counters.
* **Why Redis:** Centralizes rate-limit state in memory across horizontally scaled replicas, provides native TTL eviction for idle keys, and offloads high-frequency checks from PostgreSQL. **Trade-off:** Adds one network round-trip per request.
* **Why Lua for Atomicity:** Reading, refilling, decrementing, and persisting bucket state requires multiple operations. Executing the logic inside a single Redis Lua script guarantees atomic execution, eliminates race conditions between concurrent requests, avoids multi-command round-trips, and relies on Redis's single authoritative clock. **Trade-off:** Lua scripts are harder to unit-test outside Redis and must remain strictly bounded in execution time to avoid blocking Redis's single-threaded event loop.
* **Why Not JVM Locks:** `synchronized` or `ReentrantLock` only coordinate threads within a single JVM process; multi-replica deployments require external distributed state.
* **Failure Mode (Fail-Open):** If Redis becomes unreachable, `RateLimitFilter` logs the failure and permits traffic through so a cache outage does not cause a total service blackout.

### Split-State Authentication
Balances horizontal scalability with immediate session revocation:
* **Credential Security:** Passwords are hashed using **Argon2id**. `POST /api/login` returns uniform `401` responses for unknown usernames and incorrect passwords to prevent user enumeration.
* **Stateless Access Tokens (JWT):** Signed with `HMAC-SHA256` and scoped to a **15-minute** expiration (`sub`, `iat`, `exp` claims). `JwtAuthFilter` validates signatures cryptographically in memory without database I/O:
  ```text
  Signature = HMAC-SHA256(Base64URL(Header) + "." + Base64URL(Payload), SecretKey)
  ```
* **State-Backed Refresh Tokens:** Stored as non-reversible hashes in PostgreSQL. When an access token expires, the client transparently exchanges its refresh token at `POST /api/refresh`. Calling `POST /api/logout` immediately invalidates the database record, preventing further token renewals.

### Playlist Ordering, Concurrency, and Collaboration
* **Why relational storage:** Playlist metadata, song membership, users, and collaborator grants have stable relationships and integrity requirements. PostgreSQL foreign keys and transactions prevent dangling membership rows and keep edits atomic.
* **Why optimistic concurrency:** Track edits are expected to be short and conflicts relatively uncommon. The `playlists.version` column is mapped with JPA `@Version`; every successful structural edit touches the playlist row, so simultaneous writers cannot silently commit over one another. A stale client receives `409 Conflict` and reloads current state.
* **Why sparse ranks:** A reorder normally changes only the moved track's rank. The rank is a variable-length string of letters (`a` to `z`), ordered lexicographically. `PlaylistOrder` chooses a key between its neighbors; only when no key fits does the service rebalance ranks in the same transaction.
* **Why idempotency keys:** A client may lose the response after the database commits. Track mutations persist a `(user_id, idempotency_key)` record and a hash of the request, allowing the same request to return its original result instead of applying twice. Reusing the key for a different payload is rejected.
* **Why explicit invitations:** Playlists are private by default. Owners invite existing accounts by username; owners alone can delete playlists or alter collaborator grants, while collaborators can read and edit tracks. Visibility checks are applied to list, detail, and event-stream access.
* **Why SSE + Redis Pub/Sub:** Clients need server-to-client invalidation, not a second bidirectional command channel. Each application instance publishes a small change event through Redis Pub/Sub, and its local SSE subscribers refetch the playlist from PostgreSQL. The database remains canonical; Pub/Sub events are not the playlist state or an event log.

---

### Recently Played (Outbox + Redis)
* **Counting a listen:** The player records a song after 30 seconds of actual listening; seeking does not count.
* **Write path:** The API stores an event in a PostgreSQL outbox and returns `202`. A background processor applies it to `recently_played`, keeps the latest 50 songs, rebuilds the user's Redis sorted set, and notifies clients over SSE.
* **Read path:** Cache first (Redis), falling back to PostgreSQL and repopulating the cache.
* **Trade-off:** History is eventually consistent, and client-supplied event IDs make retries safe.

### Playlist Read Cache
Playlist details are read from Redis first and loaded from PostgreSQL on a miss (30-minute TTL). Edits evict the entry, and access is checked before the cache is read.

## Testing & Continuous Integration

### Integration & Unit Test Suites
`SandinifyApplicationTests` executes **12 full-stack `MockMvc` integration tests** covering registration, duplicate conflicts (`409`), payload validation (`400`), credential verification, enumeration resistance, tampered JWT rejection (`401`), token rotation, and post-logout revocation. Each test runs inside a `@Transactional` rollback boundary against an isolated test profile with a mocked rate limiter.

Playlist coverage adds three `MockMvc` workflows for create/reorder/idempotent replay, stale-version and collaborator authorization, and rank-gap rebalance, plus two focused rank-generation tests. The backend has **29 test methods**, the transcoding worker **11**, and the frontend **13 `node:test` cases** (adaptive playback, listen tracking, recently played state, and auth). CI runs the backend suite.

### GitHub Actions Pipeline (`.github/workflows/ci.yml`)
Every `push` and `pull_request` provisions a clean Ubuntu runner, configures Temurin Java 25 with Maven dependency caching, and runs `./mvnw test`.
* **CI Engineering Fixes:**
  1. Preserved Linux executable permissions (`git update-index --chmod=+x mvnw`) for cross-platform commits.
  2. Injected non-sensitive placeholder environment variables in CI so `@SpringBootTest` context initialization succeeds without exposing AWS credentials.
  3. Isolated CI persistence via `application-test.properties` using an in-memory H2 datasource (`@ActiveProfiles("test")`). **Trade-off:** H2 does not validate PostgreSQL-specific SQL dialects; production schema compatibility is verified separately via Flyway against PostgreSQL 16.

---

## Load Testing & Distributed Tracing
`loadtest.js` runs decoupled k6 scenarios across `signup`, `login`, `/me`, `refresh`, and `limiter` endpoints. Core service methods are annotated with OpenTelemetry's `@WithSpan` and exported via the OpenTelemetry Java Agent to Jaeger for span-level latency attribution.

### Single-Instance Baseline Results

| Scenario | Result |
| :--- | :--- |
| **Rate Limiter Burst** | 5,887 of 6,000 rapid-burst requests rejected with `429` once bucket capacity drained |
| **Login** | 100% check pass rate |
| **Signup** | 100% check pass rate |
| **`/me` (JWT Verification)** | 100% check pass rate |
| **Token Refresh** | 100% check pass rate |

<p align="center">
  <img src="https://github.com/user-attachments/assets/826969ae-978a-4b74-9881-26e89e612227" width="600" alt="Main Showcase" />
</p>

<table>
  <tr>
    <td><img src="https://github.com/user-attachments/assets/036c9c25-3988-48e7-9abb-2c07a8fe2259" width="400" alt="Image 1" /></td>
    <td><img src="https://github.com/user-attachments/assets/c51d664f-ddcc-4657-ace7-4c86f7beba37" width="400" alt="Image 2" /></td>
  </tr>
  <tr>
    <td><img src="https://github.com/user-attachments/assets/65ddef6c-e6d1-48e4-876d-4dcc4befb576" width="400" alt="Image 3" /></td>
    <td><img src="https://github.com/user-attachments/assets/28d0b019-75a9-4435-8adc-192ca9c6cd27" width="400" alt="Image 4" /></td>
  </tr>
  <tr>
    <td><img src="https://github.com/user-attachments/assets/f18c2e4c-96ff-4113-b074-a7acae6ee018" width="400" alt="Image 5" /></td>
    <td><img src="https://github.com/user-attachments/assets/c5401e0f-e989-4fab-9116-48ecfdbdc145" width="400" alt="Image 6" /></td>
  </tr>
</table>

---

## Getting Started

### Prerequisites
- Docker & Docker Compose
- Node.js 20+ (for local frontend development)
- k6 (optional, for running load tests)

### 1. Start Backend Stack (Spring Boot, PostgreSQL, Redis)
```bash
git clone https://github.com/sandinacharles1/sandinify.git
cd sandinify/backend
docker compose up --build
```
*The multi-stage Dockerfile compiles the application and bundles the OpenTelemetry Java Agent. Secrets are injected strictly via environment variables.*

### 2. Run Backend Tests
```bash
cd backend
./mvnw test
```

### 3. Run Frontend Client
```bash
cd frontend
npm ci
npm run dev
```
*The frontend reads the API base URL from `VITE_API_BASE_URL` (used by the Netlify build in production).*

### 4. Execute Load Tests
```bash
cd backend
k6 run loadtest.js
```

---

## Live Deployment

Sandinify runs in production as a split deployment: a static React/Vite frontend on **Netlify's CDN** and a containerized **Spring Boot** API with managed **PostgreSQL** and **Redis** on **Railway**. The Kubernetes (`kind`) setup below is kept for local multi-replica benchmarking; the same Docker image runs in both environments.

```text
Browser ──HTTPS──▶ Netlify CDN (React/Vite static build)
                        │  VITE_API_BASE_URL (baked in at build time)
                        ▼
                  Railway public domain (HTTPS ▶ container port 8080)
                        │
                        ▼
                  Spring Boot API (Docker, built from backend/Dockerfile)
                        ├──▶ PostgreSQL  (Railway private network, no public endpoint)
                        ├──▶ Redis       (Railway private network, rate limiter + job queue)
                        └──▶ AWS S3      (private bucket, audio + HLS chunks)
```

| Concern | Choice |
| :--- | :--- |
| Frontend hosting | Netlify (monorepo: base dir `frontend`, build `npm run build`, publish `dist`) |
| Backend hosting | Railway, Docker build with root directory `backend` |
| Datastores | Railway PostgreSQL + Redis, reached over the private network via `${{Service.VAR}}` reference variables |
| Cross-origin access | Exact-origin CORS allowlist driven by `APP_CORS_ALLOWED_ORIGIN` |
| Observability in prod | OpenTelemetry agent disabled (`OTEL_SDK_DISABLED=true`) since Jaeger runs only in the local `kind` stack |

### How It Was Set Up

1. **Railway: datastores.** Create a project, add PostgreSQL and Redis. Do not generate public domains for either.
2. **Railway: API service.** Add the GitHub repo as a service, set **Root Directory** to `backend`, and let Railway build `backend/Dockerfile`.
3. **Railway: variables on the API service.** Each service is an isolated container, so the database settings must be injected explicitly:

   | Variable | Value |
   | :--- | :--- |
   | `SPRING_DATASOURCE_URL` | `jdbc:postgresql://${{Postgres.PGHOST}}:${{Postgres.PGPORT}}/${{Postgres.PGDATABASE}}` |
   | `SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD` | `${{Postgres.PGUSER}}` / `${{Postgres.PGPASSWORD}}` |
   | `SPRING_DATA_REDIS_URL` | `${{Redis.REDIS_URL}}` |
   | `JWT_SECRET` | long random string |
   | `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_REGION`, `AWS_BUCKET_NAME` | S3 credentials |
   | `APP_CORS_ALLOWED_ORIGIN` | the Netlify origin, `https://` and no trailing slash |
   | `OTEL_SDK_DISABLED` | `true` |

4. **Railway: networking.** On the API service only, generate a public domain and point it at the port Tomcat actually binds (`8080`, confirmed from the startup log line `Tomcat initialized with port 8080`).
5. **Netlify: site.** Base directory `frontend` (no leading slash), build command `npm run build`, publish directory `dist`.
6. **Netlify: API URL.** Add `VITE_API_BASE_URL=https://<railway-domain>` (scheme included, no trailing slash) and trigger a **fresh deploy**, because Vite inlines `VITE_*` variables at build time.
7. **Verify.** Open DevTools, then sign up and log in. Requests should go to the Railway domain and return `200`/`201`.

### Deployment Post-Mortem

| Symptom | Root cause | Fix and takeaway |
| :--- | :--- | :--- |
| **Netlify "Internal Server Error", then "name invalid" on every retry** | A `/` in *Base directory* pointed Netlify at the build container's OS root. The subdomain was reserved before the failure, so retries hit "ghost" sites. | Deleted the half-created sites, cleared the base directory, and set explicit monorepo paths. A failed create can still leave side effects, so check for partial state before retrying. |
| **Frontend on a CDN cannot reach a `kind` cluster** | `kind` only listens on the developer machine's loopback (`localhost:8081`). | Moved the containerized backend to Railway and kept `k8s/` manifests for local parity. Wired the two with build-time `VITE_API_BASE_URL`. |
| **Chrome showed a CORS error, but the real problem was a crashed backend** | The browser reported a missing `Access-Control-Allow-Origin` header on the preflight request. Opening the backend URL directly showed *Application failed to respond*: Railway's edge proxy was returning a 502, which carries no CORS headers, because the JVM was crashing on startup. | Tested the backend URL directly before touching any Spring Security code, then read the startup logs. A CORS error in the browser can hide a server that never started. |
| **Flyway/HikariCP crash loop: `Connection to localhost:5432 refused`** | Services do not share environment scope on Railway, and the app's custom `DB_HOST` placeholders were not bound to a full JDBC URL, so Spring Boot fell back to `localhost`. | Set Spring Boot's canonical `SPRING_DATASOURCE_URL` using Railway reference variables. Read the first root-cause line in the stack trace instead of the surrounding framework noise. |
| **Port confusion (8081 vs 8080)** | Mixed up `kind`'s host port mapping (`8081`) with the container's Tomcat port (`8080`). | Took the port from the startup log (`Tomcat initialized with port 8080`) and set the Railway domain to match. Host ports and container ports are different things. |
| **OpenTelemetry exporter errors flooding the logs** | The Java agent kept exporting to `localhost:4318`, but Jaeger was intentionally not deployed in the free tier. | Set `OTEL_SDK_DISABLED=true` in production, which removes the noise and saves JVM memory. |
| **Database exposed to the internet** | A public domain was generated on the Postgres service by mistake. | Removed the public endpoint so API-to-Postgres and API-to-Redis traffic stays on Railway's private network. |
| **CORS failed again on a PR preview** | Netlify deploy previews get their own subdomain, which did not match the exact origin in `APP_CORS_ALLOWED_ORIGIN`. | Test on the production origin, or allow preview subdomains with `allowedOriginPatterns("https://*.netlify.app")` in the CORS config. Exact-origin matching is secure but needs a plan for preview environments. |

---

## Multi-Instance Kubernetes Deployment & Benchmarks
To validate horizontal scaling, distributed rate-limit consistency, and connection pool contention under load, Sandinify was deployed onto a multi-replica local Kubernetes cluster using **`kind`** and an **F5 NGINX Ingress Controller**.

### Request Flow Architecture
```text
k6 / Browser (localhost:8081)
       │
       ▼
kind Node Port Mapping (Host 8081 ──▶ Node 80)
       │
       ▼
F5 NGINX Ingress Controller (Routes /api for host: localhost)
       │
       ▼
sandinify ClusterIP Service
       │
       ├──▶ App Pod 1 ──┐
       │                ├──▶ Redis (Shared Rate-Limit Buckets & Job Queue)
       └──▶ App Pod 2 ──┼──▶ PostgreSQL 16 (PersistentVolumeClaim)
                        └──▶ Jaeger v2.23.0 (OTLP HTTP Traces)
```

### Infrastructure & Deployment Architecture
* **Multi-Stage Containerization:** Built a two-stage `Dockerfile` (Maven + Java 25 builder stage → slim JRE runtime stage) with `.dockerignore` excluding build artifacts and local secrets. Externalized `SPRING_DATASOURCE_URL`, `SPRING_DATA_REDIS_HOST`, and `app.cors.allowed-origin` for environment portability.
* **Cluster & Ingress Configuration (`k8s/kind-config.yaml`):** Configured an `ingress-ready=true` control-plane node mapping host port `8081` to container port `80`, routing `/api` traffic through F5 NGINX Ingress to the internal `sandinify` Service.
* **Workload Orchestration & Scoped Secrets (`k8s/kind-workloads.yaml`, `k8s/apply-kind.ps1`):** Deployed PostgreSQL (backed by a `1Gi` `PersistentVolumeClaim`), Redis, Jaeger v2.23.0, and multi-replica backend Pods configured with liveness/readiness probes and dependency `initContainers`. Automated secret injection via PowerShell, isolating database credentials (`sandinify-db-secrets`) from application/AWS keys (`sandinify-app-secrets`) under least-privilege scoping.

### Database Connection Pooling & Concurrency (HikariCP)
Sandinify manages PostgreSQL connections via **HikariCP** (default pool size: 10 per instance):
* **Connection Reuse:** Pre-warms persistent TCP connections at startup, eliminating per-request TCP handshake and PostgreSQL authentication overhead.
* **Process-Per-Connection Contention:** Because PostgreSQL forks a dedicated OS process per connection, scaling to 3 replicas (`3 pods × 10 connections = 30 active connections`) on a single physical host causes OS scheduler context switching across shared CPU cores—directly impacting `p95` tail latency during CPU-bound workloads.

### Multi-Pod Load-Testing Benchmarks

#### 1. Cold-Start Contention vs. Tuned Steady-State (3 Replicas)
Initial multi-pod benchmarks exposed severe `p95` latency spikes (17.5s) caused by simultaneous JVM JIT compilation and connection pool saturation. Allowing pod warm-up and stabilizing arrival rates eliminated request drops:

| Metric | Initial 3-Pod Run (Cold / Contended) | Tuned 3-Pod Run (Steady State) | Improvement |
| :--- | :--- | :--- | :--- |
| **Target / Achieved RPS** | 40 RPS target → 26.6 RPS | 80 RPS target → 79.6 RPS | **3.0x sustained throughput** |
| **Dropped Iterations** | 82 dropped (VU starvation) | **0 dropped** | **100% reduction in drops** |
| **Median Latency (p50)** | 36.18 ms | **28.76 ms** | **-20.5% faster median** |
| **Tail Latency (p95)** | 17,498.26 ms (~17.5s stall) | **52.27 ms** | **-99.7% reduction in p95** |
| **Max Latency** | 19,614.93 ms | **182.38 ms** | **-99.1% reduction in max** |
| **HTTP Check Pass Rate** | 100% (of completed) | **100% (2,402 / 2,402)** | Zero functional errors |

#### 2. Topology Trade-Off: 1 Pod vs. 3 Pods at 80 RPS

| Metric | 1 Pod (`one-pod-80rps`) | 3 Pods (`three-pod-80rps`) | Delta (3 Pods vs. 1 Pod) |
| :--- | :--- | :--- | :--- |
| **Achieved Throughput** | 79.92 RPS (2,404 reqs) | 79.56 RPS (2,403 reqs) | -0.45% (Equivalent) |
| **Error Rate** | 0.0% | 0.0% | Identical (100% reliable) |
| **Median Latency (p50)** | 28.45 ms | 28.76 ms | +0.31 ms (+1.1%) |
| **Tail Latency (p95)** | 40.01 ms | 52.27 ms | +12.26 ms (+30.6%) |
| **Max Latency** | 58.42 ms | 182.38 ms | +123.96 ms (CPU context switching) |

* **Architectural Analysis:** On a single physical machine, 1 pod achieves tighter tail latency (40.01 ms vs. 52.27 ms `p95`) and higher peak throughput (159.5 RPS) because adding replicas multiplies JVM memory overhead and CPU context switching without adding hardware compute. However, the 3-pod topology validates **zero-downtime high availability** and proves that stateless JWT verification and atomic Redis rate limiting remain consistent across horizontally scaled nodes.

#### 3. Complete k6 Benchmark Matrix

| Topology | Test Profile | Achieved RPS | Total Requests | Error Rate | Median (p50) | Tail (p95) |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **1 Pod** | Steady Load (60 RPS) | 59.9 RPS | 1,803 | 0.0% | 28.55 ms | 46.65 ms |
| **1 Pod** | Steady Load (80 RPS) | 79.9 RPS | 2,404 | 0.0% | 28.45 ms | 40.01 ms |
| **1 Pod** | Peak Load (160 RPS) | 159.5 RPS | 4,805 | 0.0% | 31.53 ms | 74.16 ms |
| **3 Pods** | Steady Load (60 RPS) | 56.3 RPS | 1,804 | 0.0% | 28.91 ms | 50.01 ms |
| **3 Pods** | Steady Load (80 RPS) | 79.6 RPS | 2,403 | 0.0% | 28.76 ms | 52.27 ms |
| **1 vs. 3 Pods** | Rate Limiter Burst | 45.1 / 57.5 RPS | 302 each | 99.7% (`429`) | 4.45 / 4.74 ms | 8.64 / 572.86 ms |

### Distributed Tracing & Bottleneck Isolation (OpenTelemetry)
Grouping Jaeger traces by the `k8s.pod.name` resource attribute confirmed even Ingress load distribution across all 3 pod replicas. Inspecting parent-child trace spans (`302.7 ms` average across `/api/login`) isolated exact latency contributors:

| Execution Layer | `/api/login` Span | Avg Time (% Req) | `/api/signup` Span | Avg Time (% Req) |
| :--- | :--- | :--- | :--- | :--- |
| **Argon2 Cryptography** | `argon2.verify` | **236.0 ms (81.9%)** | `argon2.hash` | **140.7 ms (73.1%)** |
| **User Lookup** | `findByUsername` (`SELECT`) | 27.9 ms (5.9%) | Username-exists (`SELECT`) | 44.7 ms (7.6%) |
| **User Persistence** | — | — | Save new user (`INSERT`) | 13.8 ms (4.5%) |
| **Refresh Token DB I/O** | Create & save token | 14.4 ms (4.8%) | Create & save token | 8.1 ms (4.2%) |
| **Rate Limiter (Redis)** | `tryTake` + Redis Lua | 3.0 ms (1.8%) | Rate limiter + Redis Lua | 10.9 ms (2.9%) |
| **JWT Signing** | JWT creation | 2.7 ms (0.7%) | JWT creation | 1.8 ms (0.4%) |
| **Framework Overhead** | Spring / HTTP serialization | — (4.9%) | Spring / HTTP serialization | — (7.2%) |

* **Key Findings:** Memory-hard Argon2 cryptography accounts for **73%–82%** of total authentication latency by design, making auth endpoints strictly CPU-bound. Database I/O accounts for **10.7%–16.3%**, while distributed Redis rate limiting and JWT signing add **< 3.5%** combined overhead.

### Production Readiness Post-Mortems

| Issue | Root Cause | Resolution |
| :--- | :--- | :--- |
| **Multi-replica schema race condition** | Concurrent Pods booting with `ddl-auto=update` issued simultaneous `CREATE TABLE` statements against an empty database. | Migrated to **Flyway** (`V1__create_initial_schema.sql`) leveraging PostgreSQL advisory locks to serialize schema migrations; set Hibernate to `validate`. |
| **Flyway silent migration skip** | Raw `org.flywaydb` dependencies did not trigger Spring Boot 4 auto-configuration. | Replaced with `spring-boot-starter-flyway` + `flyway-database-postgresql` and verified `flyway_schema_history`. |
| **Stale image tags on rollout** | Reloading `:kind` images without changing Deployment manifest specs skipped Pod recreation. | Enforced `kubectl rollout restart deployment/sandinify` post-load to pull updated image digests. |
| **PostgreSQL PVC password desync** | Official Postgres images ignore `POSTGRES_PASSWORD` when mounting pre-initialized data volumes. | Updated `apply-kind.ps1` to execute `ALTER ROLE postgres WITH PASSWORD` over the container's local Unix socket without wiping volume data. |
| **NGINX Ingress CRD & routing failures** | F5 NGINX Ingress v5.7.1 failed readiness due to missing CRDs and rejected wildcard hosts. | Pinned `crds.yaml` in `install-kind-ingress.ps1` and bound Ingress rules explicitly to `host: localhost`. |
| **Jaeger v1 deprecation** | `jaegertracing/all-in-one:1.76.0` logged EOL warnings. | Upgraded to Jaeger v2.23.0 (`cr.jaegertracing.io/jaegertracing/jaeger:2.23.0`) and verified OTLP HTTP ingestion. |

---

## Song Upload System Design
### Upload
Clarification: Redis is the Task Queue
<img width="1492" height="1047" alt="image" src="https://github.com/user-attachments/assets/4694d6e5-1f8a-4c5b-a0a1-01a88f5b9e24" />

### Processing
<img width="692" height="2257" alt="image" src="https://github.com/user-attachments/assets/97683256-21c5-4a60-b7e5-450b337fe138" />

### Recovery
<img width="1978" height="789" alt="image" src="https://github.com/user-attachments/assets/effdefa3-4fb3-44ce-bc62-06a274c86b26" />

### Data Model & Storage Layout
PostgreSQL serves as the single source of truth for track lifecycle state (`songs` table), while AWS S3 stores binary assets and Redis manages job queues.

| Column | Role |
| :--- | :--- |
| `id` | Primary key and S3 object prefix namespace |
| `title`, `artist_name` | Track display metadata |
| `genre`, `mood`, `tags`, `description` | Catalog attributes |
| `s3_key` | Source object key (`raw/{id}/original.mp3`) for worker ingestion and re-transcoding |
| `manifest_url` | Set by the worker when `READY`; the API exposes it as the proxy path `/api/songs/{id}/hls/master.m3u8` |
| `status` | Lifecycle state machine: `PENDING` → `PROCESSING` → `READY` or `FAILED` |
| `failure_reason` | First 500 characters of the worker error |
| `processing_started_at`, `processing_token`, `processing_attempts` | Job lease, ownership token, and claim count |

**S3 Key Hierarchy (Private Bucket):**
```text
raw/{id}/original.mp3                   # Immutable source upload
processed/{id}/master.m3u8              # Adaptive bitrate master playlist
processed/{id}/96k/index.m3u8           # Variant media playlist
processed/{id}/96k/chunk_000.ts ...     # 4-second independent MPEG-TS segments
processed/{id}/160k/...
processed/{id}/320k/...
```

**Redis Queue Topology:**

| Redis List Key | Purpose |
| :--- | :--- |
| `queue:song-analysis` | Primary FIFO ingestion queue (`{"song_id": 2, "s3_key": "raw/2/original.mp3"}`) |
| `queue:song-analysis:processing` | In-flight lease list for crash recovery |
| `queue:song-analysis:dead` | Dead-letter queue for malformed jobs and jobs that fail permanently or exhaust retries |

### Asynchronous Upload Flow
1. **Request Validation (`SongUploadController`):** Validates multipart payload constraints (non-empty binary file, bounded string lengths), returning `400` on invalid input.
2. **Two-Phase DB & S3 Persistence (`S3StorageService`):** Inserts the `songs` row first with a temporary UUID key to generate the authoritative numeric `id`, uploads to `raw/{id}/original.ext`, and updates `s3_key`. Compensating rollback deletes the DB record if the S3 upload fails, preventing orphaned metadata.
3. **Non-Blocking Queue Handoff (`AnalysisQueue`):** Publishes the job JSON to `queue:song-analysis` and returns `201` immediately so heavy transcoding never blocks servlet threads. If Redis is unavailable, returns `503` while preserving the S3 object and `PENDING` row.
4. **Schema Evolution:** Managed incrementally via Flyway migrations (`V2__add_manifest_url_to_songs.sql`, `V3__add_song_description.sql`, `V8__add_song_job_leases.sql`).

### Background Transcoding Worker (Python + FFmpeg)
Executed as an independent Kubernetes Deployment (`backend/transcoding_worker/main.py`) to isolate CPU-intensive FFmpeg processes from the JVM API:
* **Adaptive Tier Selection (`get_source_bitrate_kbps`, `select_tiers`):** Probes source audio via `ffprobe` and generates only bitrate tiers at or below the source bitrate (`96k`, `160k`, `320k`, minimum `96k`), preventing upsampling bloat.
* **Segmented HLS Encoding (`transcode`):** Invokes `ffmpeg` (`libmp3lame`, `44.1 kHz`, `-hls_time 4`, `-hls_playlist_type vod`, `independent_segments`) and generates `master.m3u8` with accurate `BANDWIDTH` and `CODECS` (`mp4a.40.34`) declarations.
* **At-Least-Once Reliability & Crash Recovery:**
  * Consumes jobs atomically using `BRPOPLPUSH` from `queue:song-analysis` to `queue:song-analysis:processing`, removing the item via `LREM` only after S3 upload and DB state transition succeed.
  * A job is claimed with an atomic `UPDATE ... WHERE status = 'PENDING'`, which stores a processing token. Only the token holder can mark it `READY` or `FAILED`.
  * A sweeper runs at startup and then every 30 seconds. Songs stuck in `PROCESSING` past the 15-minute lease are reset to `PENDING` and requeued.
  * Transient errors are tried up to 3 times with exponential backoff; FFmpeg has a 300-second timeout.
  * Duplicate jobs for songs that are not `PENDING` are skipped. Malformed, permanently failing, and retry-exhausted jobs go to `queue:song-analysis:dead`.

### Upload Verification, Post-Mortems & Known Limitations
* **Test Coverage:** `SongRepositoryTest` verifies the JPA entity mapping against H2; `SongUploadControllerTest` and `AnalysisQueueTest` validate compensating rollbacks and queue serialization; `test_main.py` (11 Python unit tests) validates tier selection, playlist generation, and Redis queue acknowledgments.
* **Key Post-Mortems:**
  * *Invalid Redis Command in Recovery:* Startup recovery initially issued `RPOPRPUSH` instead of `RPOPLPUSH`, causing a crash loop masked by unit test mocks. Resolved by fixing the command and asserting exact Redis command signatures in tests.
  * *S3 Bucket ACL Rejection:* Removed `ACL=public-read` from worker `put_object` calls after S3 `bucket-owner-enforced` policies rejected ACL headers.
* **Known Limitations:**
  * The lease is not renewed while FFmpeg is running, so a very long job could be requeued early.
  * A song whose queue message is lost while still `PENDING` is not picked up by the sweeper.

---

## Song Retrieval System Design
### Song Streaming & Adaptive HLS Design
<img width="935" height="1669" alt="image" src="https://github.com/user-attachments/assets/8ceeaec2-c581-46d5-ae36-a041beaaca16" />

`Homepage.jsx` queries `GET /api/songs` (authenticated via JWT), returning catalog metadata ordered newest-first (`findAllByOrderByCreatedAtDesc()`).
* **Songs retrieval  vs Song AUDIO Retrieval:** Separating lightweight JSON metadata retrieval (`GET /api/songs`) from heavy binary streaming (`GET /api/songs/{id}/hls/{*path}`) ensures instant catalog rendering while deferring audio bandwidth until playback starts. Internal storage keys (`s3_key`) and stack traces (`failure_reason`) are stripped from API responses.
* **Post-Mortems & Limitations:** Resolved stale Kubernetes pod deployments during development via explicit `kind load docker-image` + rollout restarts, and persisted session state across browser reloads via `/api/me` validation. Current retrieval lacks cursor/offset pagination and uploader ownership filtering.
---
### Authenticated HLS Byte Proxy (`GET /api/songs/{songId}/hls/{*assetPath}`)
* **Zero-Exposure S3 Proxy:** Rather than exposing a public S3 bucket or managing presigned URL expiration across multi-chunk playlists, Spring Boot authenticates the JWT and streams bytes directly from private S3 via `StreamingResponseBody`—preventing heap buffering of audio segments.
* **Path Traversal Hardening:** Enforces a strict allowlist regex (`master.m3u8` or `(96k|160k|320k)/(index.m3u8|chunk_<digits>.ts)`), rejecting malformed or traversal paths with `400 Bad Request`. Because HLS playlists use relative paths, `hls.js` resolves variant playlists and chunks seamlessly through the same authenticated route.

### Client-Side Throughput & Buffer Adaptation (`AdaptivePlayer.jsx`, `adaptivePlayback.js`)
* **Media Source Extensions (MSE):** Uses `hls.js` with custom `xhrSetup` header injection to attach Bearer JWTs to every playlist and `.ts` segment request (falling back to native HLS on Safari).
* **EWMA Bandwidth Estimation:** Initializes bitrate selection from `localStorage` throughput history (keyed by network class) or `navigator.connection` hints, applying a `0.8x` safety factor. After each `FRAG_BUFFERED` event, measured throughput is smoothed via an Exponentially Weighted Moving Average:
  ```text
  throughput_ewma = 0.3 * sample_bps + 0.7 * previous_ewma
  ```
* **Buffer Watermark Hysteresis:** Prevents stall events and quality oscillation (`maxBufferLength: 24s`, `backBufferLength: 0s`):

| Buffered Ahead | Action |
| :--- | :--- |
| **`≥ 20s`** | Calls `stopLoad()` to cap buffer at the 24s watermark (20s + one 4s chunk) |
| **`< 8s`** | Locks `autoLevelCapping` to lowest tier (`96k`) and resumes loading for rapid recovery |
| **`≥ 16s`** | Restores throughput-based quality ceiling and resumes normal adaptive switching |
| **`8s – 16s`** | Holds current ceiling (hysteresis band preventing rapid bitrate thrashing) |

* **Verification & Limitations:** Unit-tested via `node:test` (`adaptivePlayback.test.js`, 5 tests covering EWMA math, `0.8x` headroom selection, and network-key isolation). At production scale, routing chunks through a CDN with signed cookies/URLs would eliminate Java proxy hop latency.

---

## Playlist Management: Design, Implementation & Post-Mortem

This feature adds private playlists, owner-managed collaborator invitations, ordered song membership, version-checked edits, idempotent retries, and live change notifications. It reuses the app's authenticated Spring MVC API, JPA repositories, PostgreSQL/Flyway setup, existing song catalog, and React homepage.

### Opening a Playlist
<img width="3088" height="505" alt="image" src="https://github.com/user-attachments/assets/0ce0ebb3-f8c9-442a-9cc6-8166c3a3b6e3" />

### Playlist Database
<img width="2183" height="715" alt="image" src="https://github.com/user-attachments/assets/994df827-3876-4b78-bd89-a6cb1c44cb0c" />

### Concurrent Writes
<img width="1815" height="860" alt="image" src="https://github.com/user-attachments/assets/06297cef-0b68-492e-bf23-2faaa0c2dd7f" />

### Track Reordering (Fractional Indexing)
<img width="1903" height="820" alt="image" src="https://github.com/user-attachments/assets/29bd5550-a9a9-49e0-a8c5-464e21506a63" />

### Live Updates Retrieval
<img width="1815" height="860" alt="image" src="https://github.com/user-attachments/assets/2dbba215-c2c9-4d45-b78b-958d3b30b2b1" />

### Scope and Product Decisions

**Implemented in this slice**

* Create a playlist and list playlists visible to the caller.
* Read playlist metadata and ordered track details; delete a playlist as its owner.
* Add and remove songs, and move a song to a zero-based position.
* Invite an existing account by username and remove that collaborator.
* Let invited collaborators edit tracks; reserve playlist deletion and invitation management for the owner.
* Deliver edit notifications to active clients with Server-Sent Events (SSE).

**Not yet implemented**
* Public playlists, a user-search endpoint, invitation acceptance flows, per-collaborator roles, playlist artwork/CDN delivery, playlist pagination, Kafka edit queues, and WebSockets.
* Track playback transport changes. The playlist UI manages playlist membership and ordering; the existing HLS player remains responsible for playback.

### Relational Data Model

Flyway migration `backend/src/main/resources/db/migration/V4__create_playlists.sql` adds four tables:

| Table | Responsibility | Important integrity rule |
| :--- | :--- | :--- |
| `playlists` | Title, owner, timestamps, optimistic version | Owner references an existing `users` row |
| `playlist_tracks` | Song membership, rank, and adding user | `(playlist_id, song_id)` primary key prevents duplicate songs; `(playlist_id, order_key)` is unique |
| `playlist_collaborators` | Explicit user-to-playlist edit grants | Composite primary key prevents duplicate invitations |
| `playlist_edit_requests` | Idempotency record and original result version | `(user_id, idempotency_key)` is unique |

This is normalized rather than embedding song objects in a document. Songs remain canonical in `songs`; playlist tracks reference song IDs, so catalog data is not duplicated. Foreign keys and `ON DELETE CASCADE` on playlist membership/grants keep relational cleanup consistent.

### Edit and Reorder Request Lifecycle

Track writes use an authenticated request with an `expectedVersion` and an `Idempotency-Key`. The order of operations matters:

1. **Resolve caller and authorize.** The existing JWT filter puts the verified username on the request. The service resolves the user from the database, then checks playlist ownership or collaborator membership. An inaccessible playlist is reported as not found so callers cannot discover private playlist IDs.
2. **Check idempotency before version.** If the same authenticated user already submitted the same key and payload, return its saved result. This ordering is important: a legitimate retry often carries a version that is now stale precisely because the first attempt succeeded.
3. **Check the expected version.** The service rejects a stale version with `409 Conflict`. The playlist entity is also annotated with JPA `@Version`; if two transactions pass the initial check at nearly the same time, only one can successfully update the playlist row. The losing transaction rolls its track changes back.
4. **Change the rank.** For a move, the service removes the moving track from the in-memory ordered sequence, inserts it at the requested index, then finds its new neighbors. `PlaylistOrder` calculates a midpoint rank. In the normal case, only the moved track's key is written.
5. **Rebalance only when necessary.** A finite rank gap can eventually be exhausted by repeated inserts into the same interval. At that point, the service assigns temporary, unique staging keys, flushes them, and assigns evenly spaced ranks. This two-phase update avoids collisions with the table's unique `(playlist_id, order_key)` constraint.
6. **Commit version and idempotency result.** The service touches and flushes the playlist row, allowing JPA to increment the version, then records the edit result in the same transaction. The controller publishes a change notification after the service transaction returns.

Ranks are variable-length strings of the letters `a` through `z`. Keys are ordered lexicographically, and the service treats them as base-26 values so it can find a midpoint between neighboring keys without rewriting the playlist. Flyway migration `V5__convert_playlist_ranks_to_letters.sql` converts existing decimal keys while preserving their order, and `V7__expand_playlist_order_keys.sql` allows keys up to 255 characters. The key space is finite, so an exhausted interval triggers a rare rebalance rather than allowing keys to grow without bound.

### Collaborative Updates with SSE

SSE is one-way, which matches the interaction: clients send edits with ordinary authenticated REST calls; the server sends a small notification when a playlist changes. The browser then refetches the playlist, keeping PostgreSQL—not an event payload or cache—as the canonical state.

Each API instance subscribes to the Redis Pub/Sub channel. A mutation is published after its database transaction, and Redis fans it out to SSE connections held by all instances. The browser uses authenticated `fetch` plus a stream reader rather than putting the access token in an `EventSource` URL. It parses event data, reloads the current playlist, and reconnects with backoff if the connection ends.

The event hub sends periodic heartbeats, closes streams after a bounded interval so clients reconnect and resynchronize, and rechecks owner/collaborator access before sending events. This is especially important when an owner removes a collaborator while that collaborator has an open stream.

**Delivery trade-off:** Redis Pub/Sub is not durable and has no event replay. The API therefore emits invalidation-style updates, while reconnecting clients read the current database state again. If durable audit history or guaranteed event delivery becomes a requirement, add a transactional outbox and a replay cursor rather than treating Pub/Sub as a queue.

### Implementation Post-Mortem and Debugging Timeline

This section records the actual failures encountered while implementing and validating the feature. Several were environment/test-harness mistakes rather than product defects; separating those categories prevented unnecessary application changes.

| Symptom | Narrowing step | Root cause | Fix and lesson |
| :--- | :--- | :--- | :--- |
| Maven said there was no project/POM. | Checked the command's current directory and repository layout. | The wrapper was invoked from the repository root, while `pom.xml` lives under `backend/`. | Reran the wrapper with `backend/` as the working directory. Before diagnosing a build, confirm the runner is executing in the project that owns the manifest. |
| PowerShell refused `npm`; the next attempt could not find `package.json`. | Read the exact PowerShell error, then checked where the frontend manifest lives. | `npm` resolved to `npm.ps1`, blocked by execution policy; after switching to `npm.cmd`, the command was still run from the repository root. | Used `npm.cmd` from `frontend/`. On Windows, distinguish the shell shim failure from a package-manager/project-directory failure. |
| Spring could not create the test application context. | Narrowed the large Maven log to `ERROR`, `Caused by`, and the first unresolved placeholder rather than rereading the entire output. | The existing S3 service requires configuration placeholders even when a test never uploads a file; the test process did not provide those values. | Added harmless dummy S3 settings only to `backend/src/test/resources/application-test.properties`. No real credentials were copied into tests or documentation. Test-only configuration should satisfy bean construction without making tests depend on local secrets. |
| A reorder integration test failed on the expected first track. | Compared the request's `position: 1` with the returned ordered track IDs. | The implementation uses a zero-based target index. Moving the first of two tracks to index `1` correctly makes it the second track; the original assertion expected index `0`. | Corrected the test expectation, not the reorder code. Verify endpoint semantics against the response before changing implementation to satisfy a mistaken assertion. |
| The rank exhaustion unit test kept running past the exhausted gap. | Inspected the helper's return value and the test loop state. | The helper correctly returned `null`, but the test continued and treated the null upper bound as an unbounded interval. | Stop the test at the first exhausted gap, then assert the exhaustion signal. Tests need to model the operation's state transition, not just loop a guessed number of times. |
| A patch application failed partway through. | Reopened the affected files and checked which hunks had already landed. | One expected import/context line did not match; earlier hunks in the same patch had applied. | Applied only the missing edits after inspection, rather than blindly replaying the full patch. With partial edit-tool failures, inspect actual file state before retrying to avoid duplicate or conflicting changes. |
| Maven output exceeded the tool's display limit. | Used targeted `rg` searches for failure summaries and causes in the saved output. | The test process emitted extensive Spring startup/condition logs. | Read only relevant error lines and then Surefire test summaries. Narrowing large diagnostic output is faster and makes the root cause easier to distinguish from framework noise. |
| The frontend build completed with a bundle-size warning. | Checked the final Vite result and generated chunk size. | The main JavaScript chunk is above Vite's 500 KB warning threshold. | Kept this feature focused and did not add unrelated code-splitting configuration. The build passed; code splitting is a separate performance task to evaluate with bundle analysis. |

**A design issue caught before it became a leak:** an SSE connection can outlive a collaborator grant. The initial event-stream shape therefore could not assume that authorization at connection time was enough. The implementation tracks the subscriber identity, checks current visibility before event delivery and heartbeats, and completes streams that lose access. The database remains the authority for that check.

### Verification, Limitations, and Summary

**Local verification**

* `backend/mvnw.cmd test`: the backend suite passed when playlists were added, including three playlist MockMvc workflows (create/reorder/idempotent replay, stale-version and collaborator authorization, and rank rebalance) plus two rank-generation tests.
* `npm.cmd test` from `frontend/`: the adaptive-playback tests passed.
* `npm.cmd run build` from `frontend/`: production Vite build passed.
* Vite still reports the main chunk over 500 KB. This is a warning, not a build failure.

**Validation boundary and follow-up work**

* Playlist API tests run with the repository's H2 test profile. The test profile disables Redis event listeners and supplies non-production S3 placeholders so the Spring context can start without external services. These tests do not prove Flyway V4 against a live PostgreSQL server or Redis Pub/Sub delivery across multiple running instances.
* Before production rollout, run V4 on a PostgreSQL test database, exercise Redis publish/subscribe with at least two API instances, and test reconnect/access removal from a browser.
* Invitations currently target existing usernames; there is no user-search UI or acceptance workflow. Idempotency records have no cleanup/expiry policy yet. Pub/Sub is best-effort, and the client relies on refetch after reconnection rather than replaying missed events.
* Playlist lists are not paginated, and playlist detail currently resolves song metadata per track. Very large playlists should get pagination/batched song loading before scaling this path
---

## Roadmap
- **Audio Frequency Feature Extraction:** Integrate DSP spectral analysis pipeline (`song_upload/audio_analysis/`) into the transcoding worker to generate audio embeddings.
- **Trending & Analytics:** Real-time playback tracking and top-tracks aggregation.
- **In-Browser DSP Editor:** Client-side Web Audio API track trimming and EQ manipulation.
