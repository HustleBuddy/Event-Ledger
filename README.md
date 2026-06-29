# Event Ledger System

A production-quality distributed Event Ledger processing system composed of two independent microservices: the public-facing **Event Gateway** and the internal **Account Service**.

This system receives financial transaction events, validates them, deduplicates them, forwards them to the Account Service, and computes current balances correctly even when events arrive out-of-order or duplicate submissions occur.

---

## 1. Architecture Overview

```
                                  +-----------------------+
                                  |    Browser / Client   |
                                  +-----------+-----------+
                                              |
                                              | POST /events (sync REST)
                                              v
                                  +-----------+-----------+
                                  |     Event Gateway     | (Port 8080)
                                  |   (Gateway Database)  | (Local H2)
                                  +-----------+-----------+
                                              |
                                              | POST /accounts/{id}/transactions
                                              | (Propagated X-Trace-Id)
                                              v
                                  +-----------+-----------+
                                  |    Account Service    | (Port 8081)
                                  |   (Account Database)  | (Local H2)
                                  +-----------------------+
```

### Microservices
1. **Event Gateway** (Port `8080`):
   - Exposes public HTTP REST endpoints to clients.
   - Enforces request validation rules.
   - Handles deduplication/idempotency by persisting incoming event records in its local H2 database.
   - Forwards transaction applications to the Account Service with timeouts, retries, and circuit-breaker patterns.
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
2. **Retry (3 attempts with exponential backoff)**: Automatically retries on timeouts and connection failures (starts at `100ms` with `2x` multiplier) to recover from transient blips.
3. **Circuit Breaker**: Trips to `OPEN` if `50%` of requests fail in a sliding window of 10 calls. When open, requests fail-fast for `5 seconds` and throw `CallNotPermittedException` (mapped to `503 Service Unavailable`), giving the downstream service breathing room to recover.

### Trace Propagation
- For every incoming request, the `TraceIdFilter` in the Gateway extracts `X-Trace-Id` from HTTP headers or generates a random UUID trace ID if missing.
- This trace ID is bound to the SLF4J **MDC (Mapped Diagnostic Context)**.
- The `AccountServiceClient` forwards the `X-Trace-Id` header in downstream WebClient calls.
- The Account Service's `TraceIdFilter` extracts the header and registers it in its own MDC.
- Every log message and error response includes the `traceId` context.

### Observability
1. **Structured JSON Logging**: Custom Logback layout (`JsonLogLayout`) formats logs into JSON strings containing `timestamp`, `service`, `level`, `traceId`, and `message`.
2. **Custom Metrics**: Exposes metrics through Micrometer registry:
   - `duplicate_events_total` (counter of duplicate submissions)
   - `event_processing_duration` (timer measuring event processing times)
   - `request_count` (custom HTTP request counter)
   - `request_latency` (custom HTTP request latency timer)
3. **Health Checks**: `/health` (and Spring Actuator `/actuator/health`) provides status details including application status, database connectivity status, service name, and version.

---

## 3. Setup and Running

### Prerequisites
- **Java 21**
- **Maven 3.8+**
- **Docker & Docker Compose**

### Running the automated tests
To compile both modules, execute checkstyles, and run all unit, integration, and resilience tests:
```bash
mvn clean test
```

### Running with Docker Compose (Preferred)
1. Package the microservice JAR artifacts on the host machine:
   ```bash
   mvn clean package -DskipTests
   ```
2. Build images and spin up containers:
   ```bash
   docker-compose up --build
   ```
3. Services will run on:
   - **Event Gateway**: `http://localhost:8080`
   - **Account Service**: `http://localhost:8081`
   - **Swagger UI (Gateway)**: `http://localhost:8080/swagger-ui.html`
   - **Swagger UI (Account Service)**: `http://localhost:8081/swagger-ui.html`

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

---

## 4. API Endpoints & Sample Curl Commands

### Event Gateway API

#### 1. Submit a Transaction Event
- **Endpoint**: `POST http://localhost:8080/events`
- **Headers**: `Content-Type: application/json`
- **Request Body**:
  ```json
  {
    "eventId": "evt-100",
    "accountId": "acct-123",
    "type": "CREDIT",
    "amount": 150.00,
    "currency": "USD",
    "eventTimestamp": "2026-05-15T14:02:11Z",
    "metadata": {
      "source": "terminal"
    }
  }
  ```
- **Curl Command**:
  ```bash
  curl -X POST http://localhost:8080/events \
    -H "Content-Type: application/json" \
    -d "{\"eventId\":\"evt-100\",\"accountId\":\"acct-123\",\"type\":\"CREDIT\",\"amount\":150.00,\"currency\":\"USD\",\"eventTimestamp\":\"2026-05-15T14:02:11Z\",\"metadata\":{\"source\":\"terminal\"}}"
  ```

#### 2. Get Event by ID
- **Endpoint**: `GET http://localhost:8080/events/evt-100`
- **Curl Command**:
  ```bash
  curl -X GET http://localhost:8080/events/evt-100
  ```

#### 3. List Account Events
- **Endpoint**: `GET http://localhost:8080/events?account=acct-123`
- **Curl Command**:
  ```bash
  curl -X GET "http://localhost:8080/events?account=acct-123"
  ```

---

### Account Service API (Internal)

#### 1. Get Account Balance
- **Endpoint**: `GET http://localhost:8081/accounts/acct-123/balance`
- **Curl Command**:
  ```bash
  curl -X GET http://localhost:8081/accounts/acct-123/balance
  ```

#### 2. Get Account Transactions and Details
- **Endpoint**: `GET http://localhost:8081/accounts/acct-123`
- **Curl Command**:
  ```bash
  curl -X GET http://localhost:8081/accounts/acct-123
  ```

---

## 5. Assumptions, Trade-Offs, and Future Enhancements

### Assumptions
- **Currency Conversion**: The assessment assumes USD is primarily used. For multi-currency event ledgers, exchange rates would be required to yield a unified net balance.
- **In-Memory H2 DB**: The databases are in-memory SQLite/H2 databases. In production, persistent clusters like Postgres or DynamoDB would replace them.

### Trade-Offs
- **In-Memory Sorting**: In-memory sorting of transactions works perfectly for standard accounts (typically fewer than 100k transactions). However, for "hot" accounts containing millions of records, loading and sorting the entire history on every transaction would lead to latency and memory overhead.
- **Synchronous REST Communication**: Synchronous REST is simple and provides immediate balance guarantees, but couples the Gateway's availability to the Account Service.

### Future Improvements
1. **Event Sourcing / CQRS**: Introduce event sourcing at the database level to optimize historical balance lookups.
2. **Asynchronous Fallback Messaging**: Queue failed transaction posts in a local transactional outbox (using Kafka or RabbitMQ) when the Account Service is offline, instead of immediately returning a `503` error.
3. **Caching**: Cache account balances and invalidate them only on new transaction events.
