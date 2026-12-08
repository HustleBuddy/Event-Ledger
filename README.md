# Event Ledger System

[![Event Ledger CI](https://github.com/HustleBuddy/Event-Ledger/actions/workflows/ci.yml/badge.svg)](https://github.com/HustleBuddy/Event-Ledger/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange.svg)
![Spring Boot 3.4](https://img.shields.io/badge/Spring%20Boot-3.4.1-brightgreen.svg)
![Resilience4j](https://img.shields.io/badge/Resilience4j-2.2-blue.svg)
![OpenTelemetry](https://img.shields.io/badge/Observability-OTel%20%2B%20Prometheus%20%2B%20Grafana-purple.svg)

A production-quality distributed Event Ledger processing system composed of two independent microservices: the public-facing **Event Gateway** and the internal **Account Service**.

This system receives financial transaction events, validates them, deduplicates them, forwards them to the Account Service, and computes current balances correctly even when events arrive out-of-order or duplicate submissions occur.

---

## 1. Architecture Overview

```
                          ┌────────────────────────────┐
                          │     Browser / Client        │
                          └──────────┬─────────────────┘
                                     │ POST /events (sync REST)
                                     ▼
                          ┌──────────┴─────────────────┐
                          │       Event Gateway         │ :8080
                          │    ┌──────────────────┐     │
                          │    │ Rate Limiter      │     │
                          │    │ (Bucket4j per-IP) │     │
                          │    └───────┬──────────┘     │
                          │    ┌───────▼──────────┐     │
                          │    │ TraceIdFilter     │     │
                          │    │ (MDC + X-Trace-Id)│     │
                          │    └───────┬──────────┘     │
                          │    ┌───────▼──────────┐     │
                          │    │ EventService      │     │
                          │    │ (Idempotency +    │     │
                          │    │  Async Fallback)  │     │
                          │    └───────┬──────────┘     │
                          │    ┌───────▼──────────┐     │
                          │    │ Resilience4j      │     │
                          │    │ (CB + Retry +     │     │
                          │    │  Timeout + Jitter)│     │
                          │    └───────┬──────────┘     │
                          │   [Gateway H2 Database]     │
                          └──────────┬─────────────────┘
                                     │ REST + X-Trace-Id
                                     ▼
                          ┌──────────┴─────────────────┐
                          │     Account Service         │ :8081
                          │   [Account H2 Database]     │
                          └────────────────────────────┘

  ┌──────────────────── Observability Stack ────────────────────┐
  │                                                              │
  │  Spring Boot ──OTLP──▶ OTel Collector ──OTLP──▶ Jaeger     │
  │  Micrometer ──────────────────────────▶ Prometheus ──▶ Grafana │
  │                                                              │
  │  Ports:  Jaeger UI :16686  │  Prometheus :9090  │  Grafana :3000 │
  └──────────────────────────────────────────────────────────────┘
```

### Microservices

1. **Event Gateway** (Port `8080`):
   - Exposes public HTTP REST endpoints to clients.
   - Enforces request validation rules.
   - Handles deduplication/idempotency by persisting incoming event records in its local H2 database.
   - Forwards transaction applications to the Account Service with timeouts, retries, and circuit-breaker patterns.
   - Implements **rate limiting** (Bucket4j) per client IP.
   - Implements **async fallback** — when the Account Service is down, events are saved as `PENDING` and retried by a background scheduler.

2. **Account Service** (Port `8081`):
   - Internal service managing account balances and transaction logs in its local H2 database.
   - Performs out-of-order balance calculations chronologically.

---

## 2. Key Design Decisions

### Idempotency (Deduplication)
- **Gateway Level**: Every event contains a unique `eventId`. The gateway stores all processed events in a local database with a unique constraint on `eventId`. If a duplicate `eventId` is submitted, the Gateway retrieves the existing record from the database and returns the original event (status code `200 OK`) without calling the Account Service again.
- **Account Service Level**: A database constraint on `eventId` prevents applying the same transaction to an account multiple times, returning `200 OK` (skipped) to ensure idempotency.

### Out-of-Order Handling
- Events can arrive out-of-order due to upstream network delays. Instead of maintaining an incremental balance that gets corrupted by out-of-order arrivals, the **Account Service recalculates the net balance by chronologically sorting all transactions associated with the account** (`Credits - Debits` ordered by `eventTimestamp`). This sorting is executed both at the database layer (via JPA `@OrderBy("eventTimestamp ASC")`) and explicitly in-memory upon transaction insertion, ensuring final balances are always mathematically correct.

### Resilience Strategy
The Gateway calls the Account Service via **Spring WebClient** using a combination of Resilience4j patterns:
1. **Timeout (1 second)**: Stops waiting if the Account Service is unresponsive, preventing thread pool starvation.
2. **Retry (3 attempts with exponential backoff + jitter)**: Automatically retries on timeouts and connection failures. Starts at `100ms` with `2x` multiplier and `0.5` randomized jitter factor, preventing thundering herd problems when multiple clients retry simultaneously.
3. **Circuit Breaker**: Trips to `OPEN` if `50%` of requests fail in a sliding window of 10 calls. When open, requests fail-fast for `5 seconds` and throw `CallNotPermittedException` (mapped to `503 Service Unavailable`), giving the downstream service breathing room to recover.

### Async Fallback Queue
When the Account Service is unavailable, events are **never lost**:
1. The Gateway persists the event with `status=PENDING` in its local database.
2. The client receives `201 Created` with `"status": "PENDING"` in the response.
3. A `@Scheduled` background processor (`PendingEventScheduler`) retries pending events every 30 seconds.
4. On success, the event status is updated to `PROCESSED`.
5. After exceeding the maximum retry count (configurable, default 5), the event is marked `FAILED`.
6. The `pending_events_queue_size` metric gauge provides real-time visibility into the backlog.

### Rate Limiting
- **Bucket4j** token bucket algorithm applied per client IP address.
- Configurable via `gateway.ratelimit.requests-per-second` (default: 50).
- Returns `HTTP 429 Too Many Requests` with a structured JSON error body.
- Logs rejections with traceId for correlation.
- Tracks rejections via `rate_limited_requests_total` counter.

### Trace Propagation
Two complementary tracing mechanisms operate together:
1. **Custom MDC Tracing** (X-Trace-Id): For every incoming request, the `TraceIdFilter` extracts `X-Trace-Id` from HTTP headers or generates a random UUID trace ID. The `AccountServiceClient` propagates this header downstream. Every structured JSON log entry includes the traceId.
2. **OpenTelemetry / Micrometer Tracing**: Spring Boot's Micrometer Tracing with the OpenTelemetry bridge adds W3C `traceparent` headers for standard distributed trace propagation. Traces are exported via OTLP to the OpenTelemetry Collector, which forwards them to Jaeger for visualization.

### Observability
1. **Structured JSON Logging**: Custom Logback layout (`JsonLogLayout`) formats logs into JSON strings containing `timestamp`, `service`, `level`, `traceId`, and `message`.
2. **Custom Metrics** (Micrometer + Prometheus):
   - `duplicate_events_total` — counter of duplicate event submissions
   - `processed_events_total` — counter of successfully processed events
   - `failed_events_total` — counter of failed event processing attempts
   - `account_service_calls_total` — counter of calls made to Account Service
   - `account_service_failures_total` — counter of failed Account Service calls
   - `event_processing_duration_seconds` — timer measuring event processing duration
   - `rate_limited_requests_total` — counter of rate-limited requests
   - `pending_events_queue_size` — gauge of events pending retry
   - `request_count` — custom HTTP request counter
   - `request_latency` — custom HTTP request latency timer
3. **Health Checks**: `/health` (and Spring Actuator `/actuator/health`) provides status details including application status, database connectivity status, service name, and version.
4. **Grafana Dashboard**: Pre-provisioned dashboard with 10 panels covering request rate, latency percentiles, event counters, pending queue gauge, circuit breaker state, and more.

---

## 3. Setup and Running

### Prerequisites
- **Java 21**
- **Maven 3.8+**
- **Docker & Docker Compose**

### Running the automated tests
To compile both modules and run all unit, integration, and resilience tests:
```bash
mvn clean test
```

### Running with Docker Compose (Preferred)
1. Package the microservice JAR artifacts on the host machine:
   ```bash
   mvn clean package -DskipTests
   ```
2. Build images and spin up all containers:
   ```bash
   docker compose up --build
   ```
3. Services will be available at:

   | Service | URL |
   |---|---|
   | **Event Gateway** | `http://localhost:8080` |
   | **Account Service** | `http://localhost:8081` |
   | **Swagger UI (Gateway)** | `http://localhost:8080/swagger-ui.html` |
   | **Swagger UI (Account Service)** | `http://localhost:8081/swagger-ui.html` |
   | **Jaeger UI** | `http://localhost:16686` |
   | **Prometheus** | `http://localhost:9090` |
   | **Grafana** | `http://localhost:3000` (admin/admin) |
   | **Prometheus Metrics (Gateway)** | `http://localhost:8080/actuator/prometheus` |

### Running Locally (Manual)
1. Start the Account Service:
   ```bash
   cd account-service
   mvn spring-boot:run
   ```
2. In a separate terminal, start the Event Gateway:
   ```bash
   cd event-gateway
   mvn spring-boot:run
   ```

> **Note**: When running locally without Docker Compose, Jaeger, Prometheus, and Grafana will not be available. The services will still function correctly — trace export will fail silently.

---

## 4. API Endpoints & Sample Curl Commands

### Event Gateway API

#### 1. Submit a Transaction Event
```bash
curl -X POST http://localhost:8080/events \
  -H "Content-Type: application/json" \
  -d '{
    "eventId": "evt-100",
    "accountId": "acct-123",
    "type": "CREDIT",
    "amount": 150.00,
    "currency": "USD",
    "eventTimestamp": "2026-05-15T14:02:11Z",
    "metadata": { "source": "terminal" }
  }'
```
**Response** (201 Created):
```json
{
  "eventId": "evt-100",
  "accountId": "acct-123",
  "type": "CREDIT",
  "amount": 150.00,
  "currency": "USD",
  "eventTimestamp": "2026-05-15T14:02:11Z",
  "metadata": { "source": "terminal" },
  "status": "PROCESSED"
}
```

#### 2. Get Event by ID
```bash
curl -X GET http://localhost:8080/events/evt-100
```

#### 3. List Account Events (chronological order)
```bash
curl -X GET "http://localhost:8080/events?account=acct-123"
```

### Account Service API (Internal)

#### 1. Get Account Balance
```bash
curl -X GET http://localhost:8081/accounts/acct-123/balance
```

#### 2. Get Account Transactions and Details
```bash
curl -X GET http://localhost:8081/accounts/acct-123
```

---

## 5. OpenTelemetry & Jaeger

### Architecture
```
Spring Boot Service ──OTLP HTTP──▶ OTel Collector ──OTLP gRPC──▶ Jaeger
```

- **Micrometer Tracing** bridge (`micrometer-tracing-bridge-otel`) auto-instruments Spring Boot with W3C trace context propagation.
- **OTLP Exporter** sends traces to the OpenTelemetry Collector.
- **OTel Collector** receives, batches, and forwards traces to Jaeger.
- **Jaeger UI** at `http://localhost:16686` visualizes distributed traces across Gateway → Account Service.

### Verifying Traces
1. Start all services: `docker compose up --build`
2. Submit an event: `curl -X POST http://localhost:8080/events ...`
3. Open Jaeger UI at `http://localhost:16686`
4. Select service `event-gateway` → Find Traces
5. Click a trace to see the full span tree across both services

---

## 6. Prometheus & Grafana

### Prometheus
- Scrapes metrics from both services every 15 seconds.
- Configuration: [`prometheus.yml`](prometheus.yml)
- UI: `http://localhost:9090`
- Example query: `processed_events_total`

### Grafana
- **URL**: `http://localhost:3000`
- **Credentials**: admin / admin
- **Pre-provisioned dashboard**: "Event Ledger Dashboard"
- Dashboard panels include:
  - Request Rate (per second)
  - Request Latency (p95, p99)
  - Processed / Duplicate / Failed Events (stat panels)
  - Pending Queue Size (gauge)
  - Account Service Call/Failure Rate
  - Rate Limited Requests
  - Event Processing Duration (p95)
  - Circuit Breaker State

---

## 7. Retry Strategy

```
Initial call → Timeout (1s) → Retry 1 (100ms ± jitter)
                             → Retry 2 (200ms ± jitter)
                             → Retry 3 (400ms ± jitter)
                             → Circuit breaker check
                             → If all fail: event saved as PENDING
```

| Parameter | Value |
|---|---|
| Max attempts | 3 |
| Initial wait | 100ms |
| Multiplier | 2x (exponential) |
| Jitter factor | 0.5 (randomized) |
| Timeout per call | 1 second |
| Circuit breaker window | 10 calls |
| Failure rate threshold | 50% |
| CB open duration | 5 seconds |

**Why exponential backoff + jitter?**
- Exponential backoff prevents overwhelming a recovering downstream service.
- Randomized jitter prevents the "thundering herd" problem where multiple clients that experienced the same failure all retry at exactly the same time, creating a spike.

---

## 8. Pending Queue Design

```
POST /events ──▶ Save event (status=PENDING) ──▶ Try Account Service
                                                       │
                                              ┌────────┴────────┐
                                              │ Success          │ Failure
                                              │ status=PROCESSED │ Keep PENDING
                                              └─────────────────┘

PendingEventScheduler (every 30s):
  For each PENDING event:
    If retryCount >= maxRetries → status=FAILED
    Else → Try Account Service
      Success → status=PROCESSED
      Failure → retryCount++
```

| Parameter | Value | Configurable |
|---|---|---|
| Scheduler interval | 30 seconds | `gateway.pending.scheduler.interval-ms` |
| Max retries | 5 | `gateway.pending.scheduler.max-retries` |
| Queue persistence | H2 database | — |
| Idempotency | Preserved (eventId is unique) | — |

---

## 9. Rate Limiting

| Parameter | Value | Configurable |
|---|---|---|
| Algorithm | Token Bucket (Bucket4j) | — |
| Scope | Per client IP | — |
| Default rate | 50 requests/second | `gateway.ratelimit.requests-per-second` |
| Response code | 429 Too Many Requests | — |
| Response body | Structured JSON with traceId | — |

---

## 10. Assumptions, Trade-Offs, and Future Enhancements

### Assumptions
- **Currency Conversion**: The assessment assumes USD is primarily used. For multi-currency event ledgers, exchange rates would be required to yield a unified net balance.
- **In-Memory H2 DB**: The databases are in-memory SQLite/H2 databases. In production, persistent clusters like Postgres or DynamoDB would replace them.

### Trade-Offs
- **In-Memory Sorting**: In-memory sorting of transactions works perfectly for standard accounts (typically fewer than 100k transactions). However, for "hot" accounts containing millions of records, loading and sorting the entire history on every transaction would lead to latency and memory overhead.
- **Synchronous REST Communication**: Synchronous REST is simple and provides immediate balance guarantees, but couples the Gateway's availability to the Account Service. The async fallback queue mitigates this with graceful degradation.
- **In-Memory Rate Limiting**: Per-IP buckets are stored in a `ConcurrentHashMap`. In production with multiple Gateway instances behind a load balancer, a distributed cache (Redis) would be needed for global rate limiting.
- **OTel via Micrometer Bridge**: Using the Micrometer Tracing bridge rather than the full OpenTelemetry Java Agent provides simpler integration but less automatic instrumentation depth. The Java Agent approach would capture JDBC, HTTP client, and JMS spans automatically.

### Future Improvements
1. **Event Sourcing / CQRS**: Introduce event sourcing at the database level to optimize historical balance lookups.
2. **Kafka-backed Async Queue**: Replace the database-backed pending queue with Kafka for durability and scalability.
3. **Distributed Rate Limiting**: Use Redis + Bucket4j Redis proxy for consistent rate limiting across multiple Gateway instances.
4. **Contract Testing (Pact)**: Add consumer/provider contract tests between Gateway and Account Service.
5. **Caching**: Cache account balances and invalidate them only on new transaction events.

---

## 11. Docker Services Summary

| Service | Image | Port | Purpose |
|---|---|---|---|
| event-gateway | custom build | 8080 | Public API |
| account-service | custom build | 8081 | Internal account management |
| jaeger | jaegertracing/all-in-one:1.57 | 16686 | Distributed trace visualization |
| otel-collector | otel/opentelemetry-collector-contrib:0.104.0 | 4318 | Trace pipeline |
| prometheus | prom/prometheus:v2.53.0 | 9090 | Metrics scraping & storage |
| grafana | grafana/grafana:11.1.0 | 3000 | Metrics dashboards |

Start everything:
```bash
mvn clean package -DskipTests
docker compose up --build
```
