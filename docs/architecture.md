# IncidentLens Backend Architecture

## 1. Purpose and scope

IncidentLens is an AI-assisted production incident investigation backend. It accepts application telemetry, processes it asynchronously, stores searchable events, detects incidents deterministically, and optionally enriches incidents with Gemini analysis.

This document describes the backend only. The frontend will consume the REST and WebSocket contracts documented separately in `api-design.md`.

The first deployment is a modular monolith: one Spring Boot process contains the HTTP API, Kafka producer, Kafka consumer, incident engine, optional AI worker, WebSocket broker, and demo simulator. Package boundaries are feature-based so the consumer and AI worker can later be extracted without changing the domain contracts.

## 2. Architectural shape

```mermaid
flowchart TD
    A[Applications] -->|X-IncidentLens-Key| B[Ingestion API]
    B --> C[(Kafka: production-events)]
    C --> D[Event Processor]
    D --> E[Deduplication and rate state]
    D --> F[Normalize and fingerprint]
    F --> G[(OpenSearch: incidentlens-events)]
    F --> H[Incident correlation engine]
    H --> I[(PostgreSQL: durable state)]
    H --> J[(Valkey: temporary correlation keys)]
    H --> K[WebSocket publisher]
    I --> L[User REST APIs]
    G --> L
    I --> M[Evidence builder]
    M --> N[Optional Gemini provider]
    N --> I
    H --> K
```

### Request and processing boundaries

The ingestion request performs only API-key authentication, project/environment/service resolution, validation, server metadata enrichment, and Kafka publication. It returns `202 Accepted` after Kafka accepts the event. It does not perform OpenSearch writes, incident correlation, or AI work.

The Kafka consumer owns the processing pipeline:

```text
Kafka event -> validate -> deduplicate -> normalize -> fingerprint
-> OpenSearch write -> ERROR/FATAL correlation -> PostgreSQL update
-> WebSocket notification
```

The consumer acknowledges only after required processing succeeds. Bounded retries and a dead-letter topic are preferred over infinite retries.

## 3. Why each datastore exists

### PostgreSQL: source of truth for application and incident state

PostgreSQL is relational, transactional, durable, and easy to run locally or on a free managed tier. It stores users, tenant-owned configuration, incidents, affected-service relationships, event references, and AI-analysis lifecycle state.

It is deliberately not the raw-log store: copying full log payloads into PostgreSQL would make incident transactions large and expensive. PostgreSQL keeps only references needed to reconstruct timelines from OpenSearch.

### OpenSearch: searchable telemetry

OpenSearch is optimized for high-volume event indexing and filtered text/time searches. The MVP uses one shared `incidentlens-events` index with explicit mappings and a mandatory `projectId` filter on every query. A shared index avoids one index per tenant and the resulting operational overhead.

Raw telemetry is disposable and has configurable retention (default seven days). Incident metadata remains durable in PostgreSQL after raw events expire.

### Valkey: temporary, recoverable state

Valkey stores deduplication markers, API-key rate-limit counters, and fast trace/fingerprint-to-incident mappings. These keys have TTLs and are not the source of truth. If Valkey is flushed, correlation falls back to PostgreSQL queries where necessary; the system must not silently delete or corrupt incidents.

### Kafka: decoupling and buffering

Kafka absorbs bursts, separates client latency from processing latency, and provides a clean seam for future worker replicas. The MVP uses one topic, `production-events`, partitioned by `projectId`; this preserves per-project ordering while avoiding premature topic proliferation.

## 4. Feature boundaries

```text
com.incidentlens
├── auth          registration, login, password hashing, JWT
├── project       project ownership and project APIs
├── environment   project environments
├── service       registered application services
├── ingestion     event DTOs, API-key ingress, Kafka producer
├── telemetry     canonical event, normalization, fingerprint, OpenSearch
├── incident      domain, correlation, severity, persistence, APIs
├── analysis      evidence building, provider abstraction, Gemini worker
├── realtime      WebSocket configuration and event publishing
├── simulator     guarded demo scenarios routed through ingestion
└── shared        security, configuration, errors, validation utilities
```

Controllers translate HTTP DTOs into application commands. They do not expose JPA entities. Kafka listeners translate messages into canonical internal events and delegate to an application service; correlation rules never live in the listener.

## 5. Database design

### Tables and relationships

```mermaid
erDiagram
    users ||--o{ projects : owns
    projects ||--o{ environments : contains
    projects ||--o{ registered_services : contains
    environments ||--o{ registered_services : scopes
    projects ||--o{ project_api_keys : authenticates
    projects ||--o{ incidents : contains
    incidents ||--o{ incident_services : affects
    registered_services ||--o{ incident_services : participates
    incidents ||--o{ incident_event_references : references
    incidents ||--o{ ai_analyses : explains
```

### Relational decisions

- Use UUID primary keys generated by the application or database. UUIDs avoid exposing sequential tenant counts and work well across future worker instances.
- Store timestamps as `timestamp with time zone` and serialize them as ISO-8601 UTC.
- Enforce email uniqueness in PostgreSQL, not only in Java validation.
- Enforce `(project_id, environment_id, name)` uniqueness for registered services.
- Enforce `(project_id, key_prefix)` uniqueness for API-key lookup/display.
- Enforce one active correlation identity per incident-service pair with a composite key on `incident_services`.
- Add indexes for ownership paths (`projects.user_id`), incident lists (`incidents.project_id, status, last_seen_at`), and event references (`incident_event_references.incident_id, timestamp`).
- Use Flyway versioned migrations; schema changes are append-only and reviewed with the code that uses them.

### API-key storage decision

Generate at least 32 random bytes and encode the raw key as URL-safe text. Return the raw key only on creation. Persist a short prefix for identification and an HMAC-SHA-256 digest using `API_KEY_PEPPER` for deterministic lookup. HMAC is appropriate because keys are high entropy and the pepper is kept outside the database. Revocation is represented by status and `revoked_at`.

### Incident state model

`OPEN -> INVESTIGATING -> RESOLVED` is the normal path. `OPEN -> RESOLVED` is allowed. Resolved incidents are not reopened by later events; a later failure creates a new incident. PostgreSQL transactions update the incident, affected-service row, event reference, and severity together.

## 6. Incident detection algorithm

Only `ERROR` and `FATAL` events can create or update incidents. DEBUG/INFO/WARN events are still indexed and searchable.

1. Claim the deduplication key `dedup:event:{projectId}:{eventId}` with `SET NX EX` (default 24 hours). If the key already exists, stop without counters, indexing, or WebSocket output.
2. Normalize the message without removing meaningful text: UUIDs become `<UUID>`, long numbers become `<NUMBER>`, hexadecimal identifiers become `<HEX>`, and common request-id values become `<REQUEST_ID>`.
3. Fingerprint `projectId | environmentId | serviceId | exceptionType | normalizedMessage` with SHA-256 hex.
4. Index the canonical event in OpenSearch.
5. For ERROR/FATAL, try Valkey trace mapping first, then fingerprint mapping. A mapping is valid only for the same project/environment, an OPEN or INVESTIGATING incident, and a five-minute configurable window.
6. If Valkey misses, query PostgreSQL by the same identity and window. This is the recovery path after cache loss.
7. Update or create one incident transactionally. Attach an `incident_event_reference`, upsert each `incident_service`, update count/timestamps, and recalculate severity.
8. Refresh the relevant Valkey mappings with a TTL slightly longer than the correlation window and publish one WebSocket event after commit.

Trace identity wins over fingerprint identity, allowing a distributed trace across multiple services to become one incident. Fingerprint identity handles repeated failures with no trace ID.

### Severity rules

Severity is monotonic within an active incident and uses the highest applicable rule:

```text
FATAL or event_count >= 100              CRITICAL
event_count >= 20 or services >= 3       HIGH
event_count >= 5 or services >= 2        MEDIUM
otherwise                                LOW
```

## 7. Reliability and security decisions

- User APIs use JWT Bearer tokens; telemetry ingestion uses only `X-IncidentLens-Key`.
- Every project-scoped operation resolves the project through the authenticated user before accessing a child resource. OpenSearch always includes the authorized `projectId` filter.
- API-key ingestion is rate-limited per project using a Valkey counter/window. Configurable payload limits reject oversized messages and metadata.
- ProblemDetail responses hide SQL, stack traces, credentials, and infrastructure URLs.
- AI is optional. Missing Gemini configuration leaves core detection and search operational; analysis transitions to `FAILED` with a safe failure reason and remains retryable.
- WebSocket destinations are project-scoped. Subscription authorization verifies the JWT user owns the project.
- Raw application logs use structured fields such as event ID, project ID, incident ID, and trace ID, but never raw API keys, JWTs, passwords, or Gemini credentials.

## 8. Deployment and evolution

Docker Compose runs PostgreSQL, Kafka in KRaft mode, OpenSearch, and Valkey locally. The Spring Boot process can run on the host or in a fifth container.

Future scaling keeps the REST API stateless behind a load balancer and runs independent Kafka worker replicas. PostgreSQL remains durable state; OpenSearch can later move hot telemetry to ClickHouse or archive to S3-compatible storage. Future extensions include OpenTelemetry ingestion, Prometheus/Grafana, retry topics/DLT hardening, anomaly detection, dependency graphs, and Slack/email alerts.

The MVP intentionally does not introduce separate microservices, a second Kafka job topic for AI, or a cloud-vendor SDK.

