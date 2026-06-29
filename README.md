# Event Ledger System

An event ledger processing system composed of two independent microservices: **Event Gateway API** and **Account Service**.

## Architecture Overview

```
                          ┌──────────────────────┐
Browser / Client ──────→  │   Event Gateway      │ (Port 8080)
                          │   (public-facing)    │
                          └──────┬───────────────┘
                                 │ REST (sync) via WebClient
                                 ▼
                          ┌──────────────────────┐
                          │   Account Service    │ (Port 8081)
                          │   (internal)         │
                          └──────────────────────┘
```

- **Event Gateway API**: Exposes client endpoints to receive transaction events, performs validation, enforces idempotency, logs events to its database, and routes transaction applications to the Account Service.
- **Account Service**: Exposes internal REST endpoints to apply transactions, recalculate balances, and query transactions and balances.

## Key Features

1. **Idempotency**: Prevents processing duplicate events (checked via `eventId` at both the Gateway and Account Service database constraints).
2. **Out-of-order Tolerance**: Dynamically recalculates the net balance from transaction history chronologically (ordered by `eventTimestamp`), ensuring final balances are correct regardless of event arrival sequence.
3. **Distributed Tracing**: Automatically extracts or generates a `traceId` via servlet filters (`X-Trace-Id` header) and propagates it across HTTP requests.
4. **Structured Logging**: Outputs JSON-formatted logs containing `timestamp`, `traceId`, `service`, `level`, and `message`.
5. **Resiliency**: Configured with a **Circuit Breaker** ( trips open after repeated failures), **Retry with exponential backoff** (for transient issues), and **Timeout** (1-second limit) on the Gateway-to-Account Service connection.

---

## Prerequisites

- **Java 21**
- **Maven 3.8+**
- **Docker & Docker Compose** (Optional, for containerized running)

---

## How to Build and Run the Tests

To build the project modules and run all automated tests (unit, integration, resilience, and trace propagation tests):

```bash
mvn clean test
```

---

## How to Run the Services

### Option A: Using Docker Compose (Preferred)

1. Package the applications first on your host machine:
   ```bash
   mvn clean package -DskipTests
   ```
2. Start the services using Docker Compose:
   ```bash
   docker-compose up --build
   ```
3. The services will be accessible at:
   - **Event Gateway**: `http://localhost:8080`
   - **Account Service**: `http://localhost:8081`

### Option B: Running Locally (Manual)

You can run both services independently using Maven:

1. **Start the Account Service**:
   ```bash
   cd account-service
   mvn spring-boot:run
   ```
2. **Start the Event Gateway**:
   ```bash
   cd event-gateway
   mvn spring-boot:run
   ```

---

## Resiliency Design Decisions

We implemented three key resilience patterns on the Gateway call to the Account Service via **Resilience4j** and **Spring WebClient**:

1. **Timeout (1s)**: Enforces a 1-second timeout on requests. This prevents threads from hanging indefinitely when the Account Service is slow, allowing the Gateway to fail fast.
2. **Retry (3 attempts, exponential backoff)**: Transient network blips or timeouts trigger retries (initial wait `100ms`, `2x` multiplier) to recover automatically.
3. **Circuit Breaker**: Monitored across a sliding window of 10 calls. If `50%` of calls fail (due to connect exceptions or timeouts), the circuit opens for `5 seconds`, immediately rejecting subsequent requests (failing fast) to let the Account Service recover.
