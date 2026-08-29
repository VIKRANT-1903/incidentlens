# IncidentLens Implementation Plan

This is the build sequence for the backend. The user has explicitly chosen design-first implementation and has deferred test-first implementation and Mockito/unit-test scaffolding. Verification during implementation should therefore emphasize compilation, integration behavior, container startup, API smoke checks, and documented limitations.

## Phase 0 — Design and repository foundation

- [x] Inspect the repository and confirm it is a greenfield workspace.
- [x] Record architecture and datastore decisions in `docs/architecture.md`.
- [x] Record REST, authentication, WebSocket, and simulator contracts in `docs/api-design.md`.
- [x] Create this phased implementation checklist.
- [ ] Choose the exact Spring Boot 3.x, Java 21, Maven, and library versions.
- [ ] Add Maven Wrapper, `.gitignore`, README skeleton, and application profiles.

## Phase 1 — Foundation and tenant configuration

- [ ] Create the Spring Boot application and package-by-feature modules.
- [ ] Add configuration binding for PostgreSQL, JWT, API-key pepper, and environment-driven settings.
- [ ] Add Flyway migrations for users, projects, environments, registered services, project API keys, and indexes/constraints.
- [ ] Implement registration with BCrypt and login with signed JWTs.
- [ ] Implement project, environment, service, and API-key APIs with ownership checks.
- [ ] Verify migrations and startup against PostgreSQL in Docker Compose.

Database learning checkpoint: understand primary keys, foreign keys, unique constraints, indexes, transaction boundaries, Flyway versioning, and why raw logs do not belong in the relational schema.

## Phase 2 — Event ingress and Kafka

- [ ] Define request DTOs separately from the canonical `ProductionEvent` model.
- [ ] Implement API-key HMAC lookup, revocation checks, and last-used timestamp updates.
- [ ] Validate event level, timestamp, IDs, message length, metadata size, environment, and registered service.
- [ ] Add configurable Kafka producer for `production-events`, keyed by project ID.
- [ ] Add consumer configuration, bounded retries, and optional `production-events.DLT`.
- [ ] Return `202 Accepted` only after Kafka publication succeeds.
- [ ] Verify an event is visible to the consumer with local Kafka.

Kafka learning checkpoint: partitions, keys, consumer groups, offset acknowledgement, retries, and why HTTP should not synchronously perform incident work.

## Phase 3 — Telemetry processing and search

- [ ] Implement message normalization as a focused component.
- [ ] Implement deterministic SHA-256 fingerprint generation.
- [ ] Add OpenSearch client/configuration and explicit `incidentlens-events` mappings.
- [ ] Index canonical events after deduplication.
- [ ] Implement project-scoped log search with filters and bounded pagination.
- [ ] Add configurable seven-day retention cleanup strategy without touching PostgreSQL.
- [ ] Verify raw events and trace searches in OpenSearch.

Search learning checkpoint: keyword versus text fields, bool filters, time ranges, mappings, pagination, and tenant isolation in every query.

## Phase 4 — Incident engine

- [ ] Add Valkey client/configuration and atomic deduplication markers.
- [ ] Add configurable rate limiting per project/API key.
- [ ] Implement trace and fingerprint correlation behind a dedicated interface.
- [ ] Implement PostgreSQL fallback lookup after Valkey misses.
- [ ] Implement incident creation/update transactions and incident-service upserts.
- [ ] Implement monotonic severity calculation and deterministic incident titles.
- [ ] Publish one realtime update after a successful transaction.
- [ ] Exercise the distributed-failure scenario and confirm one incident, three services, and three events.

Incident learning checkpoint: cache-aside recovery, idempotency, transaction ordering, race conditions, correlation windows, and why PostgreSQL remains authoritative.

## Phase 5 — Incident APIs and timelines

- [ ] Implement incident list filters and pagination.
- [ ] Implement incident details and bounded OpenSearch-backed timeline.
- [ ] Implement status transition validation and audit timestamps.
- [ ] Verify cross-user project and incident access is denied.

## Phase 6 — Realtime backend

- [ ] Configure WebSocket/STOMP endpoint and project destinations.
- [ ] Authorize subscriptions against JWT project ownership.
- [ ] Emit created, updated, status-changed, and AI-result message types.
- [ ] Document the frontend subscription contract.

## Phase 7 — Optional AI RCA

- [ ] Define `IncidentAnalysisProvider` and a deterministic evidence builder.
- [ ] Add bounded evidence: duration, services, counts, fingerprints, exceptions, first/latest events, traces, severity.
- [ ] Add optional Gemini HTTP integration driven by `GEMINI_API_KEY` and `GEMINI_MODEL`.
- [ ] Validate structured output and persist PENDING/RUNNING/COMPLETED/FAILED lifecycle states.
- [ ] Run analysis asynchronously on a bounded executor with per-incident locking.
- [ ] Implement retry and safe failure behavior when Gemini is absent or unavailable.

AI learning checkpoint: provider abstraction, prompt input limits, structured parsing, asynchronous jobs, failure isolation, and why AI cannot decide incident existence.

## Phase 8 — Demo simulator

- [ ] Guard simulator routes with `INCIDENTLENS_DEMO_ENABLED`.
- [ ] Implement all five scenarios and `demo.max-events-per-scenario` safeguards.
- [ ] Route generated events through the same API/application Kafka producer path.
- [ ] Verify distributed failure and error-spike behavior without direct incident inserts.

## Phase 9 — Reliability and operations

- [ ] Complete request/body/metadata limits and ProblemDetail handling.
- [ ] Complete deduplication failure ordering and retry/DLT behavior.
- [ ] Add Actuator health/info/metrics and structured logging fields.
- [ ] Add Docker Compose for PostgreSQL, Kafka KRaft, OpenSearch, and Valkey.
- [ ] Add OpenAPI/Swagger annotations and generated local UI.
- [ ] Add k6 smoke/load scripts for configurable 100/500/1000 events per second.
- [ ] Document actual verification results; never invent benchmark numbers.

## Phase 10 — Final verification and handoff

- [ ] Run `./mvnw clean verify` and record the result.
- [ ] Start Docker infrastructure and verify Flyway migrations.
- [ ] Run the ShopFlow MVP flow: create project/environment/services/key, emit the three-event distributed trace, search by trace, inspect one incident, and confirm duplicate suppression.
- [ ] Verify WebSocket incident update.
- [ ] Verify Gemini completion when configured and FAILED/retry behavior when unavailable.
- [ ] Finish README with setup, environment variables, API examples, algorithms, testing, load testing, and scaling notes.
- [ ] Record any unverified infrastructure limitation explicitly.

## Configuration inventory

At implementation time, bind these settings from environment variables or profile files:

```text
POSTGRES_*                 Kafka bootstrap/topic/group settings
OPENSEARCH_URL             VALKEY_URL
JWT_SECRET                 API_KEY_PEPPER
GEMINI_API_KEY             GEMINI_MODEL
INCIDENTLENS_DEMO_ENABLED  DEMO_MAX_EVENTS_PER_SCENARIO
LOG_RETENTION_DAYS         CORRELATION_WINDOW_SECONDS
INGESTION_RATE_LIMIT       EVENT_MESSAGE_MAX_LENGTH
METADATA_MAX_BYTES         TRACE_ID_MAX_LENGTH
```

Local profiles may provide non-secret defaults for localhost infrastructure. Production requires secrets through the environment and must not commit credentials.

