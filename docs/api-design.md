# IncidentLens API Design

## Conventions

- Base path: `/api/v1`
- JSON request/response bodies use camelCase.
- Times are ISO-8601 UTC.
- User APIs require `Authorization: Bearer <jwt>`.
- Event ingestion requires `X-IncidentLens-Key: <api-key>` and does not require a JWT.
- Errors use RFC 7807 `ProblemDetail` with `type`, `title`, `status`, `detail`, and `instance`.
- Collection endpoints default to 50 records and cap `size` at 200.

## Authentication

### `POST /auth/register`

Request: `email`, `password`, `displayName`. Passwords are BCrypt-hashed. Response: created user profile and no password fields.

### `POST /auth/login`

Request: `email`, `password`.

Response:

```json
{"accessToken":"<jwt>","tokenType":"Bearer","expiresIn":3600}
```

## Project configuration

### `POST /projects`

Creates an owned project. Request: `name`, optional `description`. The implementation may create PRODUCTION, QA, and DEVELOPMENT environments automatically; this is the selected MVP UX decision.

### `GET /projects`

Lists projects owned by the authenticated user.

### `GET /projects/{projectId}`

Returns project metadata, owned-only.

### `POST /projects/{projectId}/environments`

Request: `name`. Environment names are custom strings, normalized for comparison but displayed as supplied.

### `GET /projects/{projectId}/environments`

Lists environments after ownership verification.

### `POST /projects/{projectId}/services`

Request: `environment`, `name`, optional `description`. The environment must belong to the same project.

### `GET /projects/{projectId}/services`

Lists services, optionally filtered by environment.

### `POST /projects/{projectId}/api-keys`

Creates a high-entropy key. The response includes the complete `key` exactly once, plus `id`, `prefix`, `status`, and timestamps. The raw value is never persisted or returned later.

### `GET /projects/{projectId}/api-keys`

Lists metadata only: `id`, `prefix`, `status`, `createdAt`, `lastUsedAt`, `revokedAt`.

### `DELETE /projects/{projectId}/api-keys/{keyId}`

Revokes the key. This is idempotent from the client's perspective.

## Event ingestion

### `POST /events`

Headers: `X-IncidentLens-Key`.

Request:

```json
{
  "eventId":"evt-189292",
  "service":"payment-service",
  "environment":"PRODUCTION",
  "timestamp":"2026-08-29T10:30:04Z",
  "level":"ERROR",
  "message":"Payment provider timeout",
  "exceptionType":"TimeoutException",
  "traceId":"trace-abc-123",
  "metadata":{"orderId":"ORD-991"}
}
```

Response: `202 Accepted`, containing `eventId` and an acceptance status. Invalid key is `401`; revoked/unauthorized key is `403`; malformed payload is `400`; rate limit is `429`; configured body limit is `413`.

## Logs

### `GET /projects/{projectId}/logs`

Query filters: `environment`, `service`, `level`, `from`, `to`, `traceId`, `exceptionType`, `query`, `page`/cursor, and `size`.

The server verifies project ownership and injects `projectId` into the OpenSearch bool query. Results contain event ID, timestamps, service, level, message, exception, trace ID, fingerprint, metadata, and optional incident ID. No unlimited result set is allowed.

## Incidents

### `GET /projects/{projectId}/incidents`

Filters: `status`, `severity`, `environment`, `from`, `to`, and pagination. Results include summary fields, counts, affected-service count, and timestamps.

### `GET /incidents/{incidentId}`

Returns incident metadata, status/severity, first/last seen, event count, affected services, AI analysis summary/status, and a bounded recent timeline. Timeline details are fetched from OpenSearch using incident references; PostgreSQL does not duplicate raw logs.

### `PATCH /incidents/{incidentId}/status`

Request: `{ "status": "INVESTIGATING" }`. Allowed transitions: OPEN to INVESTIGATING, OPEN to RESOLVED, and INVESTIGATING to RESOLVED. Invalid transitions return `409` or `400` consistently.

## AI analysis

### `POST /incidents/{incidentId}/analysis`

Creates one pending/running analysis job and returns `202 Accepted`. A per-incident lock prevents simultaneous jobs.

### `POST /incidents/{incidentId}/analysis/retry`

Retries a FAILED analysis after verifying ownership and no active job. Gemini output is parsed and validated into summary, likely root cause, confidence, evidence, suggested actions, and model.

## Demo simulator

### `POST /demo/scenarios/{scenario}`

Available scenarios: `payment-failure`, `database-outage`, `error-spike`, `distributed-failure`, and `normal-traffic`. The endpoint exists only when demo mode is enabled and always submits generated events through the normal ingestion/Kafka path. A configured maximum event count prevents public abuse. `distributed-failure` emits one trace across database-service, payment-service, and order-service.

## Real-time events

WebSocket/STOMP clients subscribe conceptually to `/topic/projects/{projectId}/incidents`. Server messages contain `type`, `projectId`, `incidentId`, event timestamp, and a compact incident summary. Types are `INCIDENT_CREATED`, `INCIDENT_UPDATED`, `INCIDENT_STATUS_CHANGED`, `AI_ANALYSIS_COMPLETED`, and `AI_ANALYSIS_FAILED`. Subscription authorization checks JWT ownership.

## Operational endpoints

Actuator exposes health and info publicly or behind deployment authentication according to environment. Metrics are protected and include event received/processed/duplicate/failed, incidents created/updated, AI success/failure, and latency timers.

