# EventBridge

EventBridge is a production-ready Spring Boot 3 (Java 21) service for event ingestion and delivery using the transactional outbox pattern, Kafka, PostgreSQL, and Redis-backed rate limiting. It exposes an HTTP API for ingest, persists events idempotently, publishes to Kafka via a scheduled outbox publisher, and processes events with a dedicated Kafka consumer. Metrics are exported via Prometheus.

- Group: com.manav.eventbridge
- Artifact: eventbridge
- Java: 21
- Spring Boot: 3.3.x
- Key dependencies: web, data-jpa, kafka, actuator, postgresql, redis, lombok, micrometer

## Features

- HTTP ingest endpoint: POST /api/v1/events
  - Validates request, requires idempotencyKey, returns 202 Accepted with eventId and status=PENDING.
  - Deduplicates by idempotencyKey at the DB layer (idempotent upserts).
- Rate limiting (Redis)
  - Global fixed-window (60s) per client using X-Client-Id header.
  - Enforces 100 requests/minute with standard headers (X-RateLimit-*) and 429 with Retry-After.
- Transactional Outbox
  - Writes an outbox row within the same DB transaction as ingest.
  - Scheduled publisher batches, retries with bounded attempts and marks FAILED at the cap.
- Kafka integration
  - Producer idempotence enabled; JSON messages without type headers.
  - Consumer with exponential backoff, dead-letter publishing, and IllegalArgumentException marked non-retryable.
- Observability
  - Micrometer metrics with Prometheus scrape at /actuator/prometheus.
  - Counters: events_received_total, events_processed_total, events_failed_total, retry_attempts_total, rate_limit_rejections_total.
  - Timer: processing_latency_ms (histogram, p95/p99).
- Deployability
  - Multi-stage Dockerfile (non-root).
  - docker-compose stack: Kafka (KRaft), Postgres, Redis, Prometheus, Grafana, Application.
  - Kubernetes production deployment guidance in docs/DEPLOYMENT.md.

## API

Endpoint
- POST /api/v1/events
- Headers:
  - Content-Type: application/json
  - X-Client-Id: your_client_id (required for any /api/** route; used by rate limiter)
- Request body (payload must be a valid JSON string; it is parsed server-side):
```json
{
  "eventType": "user.created",
  "payload": "{\"userId\": 123, \"email\": \"a@b.c\"}",
  "idempotencyKey": "dedupe-key-123"
}
```

Responses
- 202 Accepted:
```json
{
  "eventId": "c6b1b5a1-1f65-4b7f-96f2-2b3a5fffe0d1",
  "status": "PENDING"
}
```
- 400 Bad Request (validation or missing header):
```json
{ "message": "validation failed", "errors": { "field": "reason" } }
```
or
```json
{ "message": "missing X-Client-Id header" }
```
- 429 Too Many Requests:
```json
{ "message": "rate limit exceeded" }
```
- 5xx:
```json
{ "message": "internal server error" }
```

Rate limit headers on every /api/** request when X-Client-Id is present:
- X-RateLimit-Limit: 100
- X-RateLimit-Remaining: N
- X-RateLimit-Reset: epochSeconds
- Retry-After: seconds (only on 429)

cURL example
```bash
curl -i -X POST http://localhost:8080/api/v1/events \
  -H "Content-Type: application/json" \
  -H "X-Client-Id: demo-client" \
  -d '{"eventType":"user.created","payload":"{\"userId\":123}","idempotencyKey":"u-123"}'
```

## Architecture (runtime)

- API (web) receives events, validates and persists Event + OutboxEvent within a single transaction, responds 202.
- OutboxPublisherService (scheduled) claims NEW outbox rows in batches, publishes to Kafka topic (default: event-topic) and sets status to PUBLISHED or NEW/FAILED with bounded retries.
- EventConsumerService subscribes to event-topic, processes messages idempotently using a ProcessedMessage marker table (PROCESSING/COMPLETED/FAILED) and records latency and outcome metrics.
- GlobalExceptionHandler maps validation and domain errors to 400; all other errors to 500 while incrementing metrics.
- RateLimitFilter runs for /api/**, requiring X-Client-Id and enforcing Redis-backed limits.

## Configuration (environment-driven; no secrets committed)

See `src/main/resources/application.yml` for full structure and defaults.

- SERVER_PORT (default 8080)
- DB_URL / DB_USERNAME / DB_PASSWORD
- DB_MAX_POOL_SIZE / DB_MIN_IDLE / DB_CONNECTION_TIMEOUT_MS / DB_IDLE_TIMEOUT_MS / DB_MAX_LIFETIME_MS
- REDIS_HOST / REDIS_PORT / REDIS_PASSWORD
- KAFKA_BOOTSTRAP_SERVERS
- KAFKA_CONSUMER_GROUP_ID (default eventbridge-group)
- KAFKA_DEAD_LETTER_TOPIC (default dead-letter-topic)
- OUTBOX_PUBLISHER_TOPIC (default event-topic)
- OUTBOX_PUBLISHER_BATCH_SIZE (default 50)
- OUTBOX_PUBLISHER_MAX_ATTEMPTS (default 10)
- OUTBOX_PUBLISHER_FIXED_DELAY (default 2000 ms)
- OUTBOX_PUBLISHER_STALE_SECONDS (default 60)
- MANAGEMENT_ENDPOINTS (default health,info,prometheus)
- HEALTH_DETAILS (default when_authorized)
- LOG_LEVEL_ROOT (default INFO)
- Note: Rate limiter window and limit are currently fixed at 100 req/min (see `RateLimiterService`).

## Build and Run

Maven
```bash
# Build (skip tests)
./mvnw -q -DskipTests package

# Run (foreground)
./mvnw spring-boot:run
```

Docker (image)
```bash
docker build -t eventbridge:local .
docker run --rm -p 8080:8080 \
  -e KAFKA_BOOTSTRAP_SERVERS=localhost:9092 \
  -e DB_URL=jdbc:postgresql://localhost:5432/eventbridge \
  -e DB_USERNAME=eventbridge -e DB_PASSWORD=eventbridge \
  -e REDIS_HOST=localhost -e REDIS_PORT=6379 \
  eventbridge:local
```

docker-compose (recommended local stack)
```bash
# Start everything (Kafka, Postgres, Redis, Prometheus, Grafana, App)
docker compose up -d --build

# Tail app logs
docker compose logs -f application

# Stop (keep volumes) / remove with volumes
docker compose down
docker compose down -v
```

Default local endpoints
- API: http://localhost:8080
- Prometheus: http://localhost:9090
- Grafana: http://localhost:3000 (admin/admin by default)
- Kafka (container network): kafka:9092; external: localhost:9092
- Postgres: localhost:5432 (db/user/password: eventbridge)
- Redis: localhost:6379

Healthcheck/Actuator
- /actuator/health
- /actuator/info
- /actuator/prometheus

## Metrics

Custom Micrometer metrics (scraped at `/actuator/prometheus`):
- events_received_total
- events_processed_total
- events_failed_total
- retry_attempts_total
- rate_limit_rejections_total
- processing_latency_ms (histogram; p95/p99)

Prometheus scrape (compose): `prometheus.yml` targets `application:8080/actuator/prometheus`.

## Kafka behavior

Producer
- acks=all, enable.idempotence=true, retries=5, JSON serializer (no type headers).

Consumer
- Exponential backoff (2s, 4s, 8s) with max 3 retries.
- IllegalArgumentException is non-retryable and sent directly to DLT.
- Dead-letter topic configurable via `KAFKA_DEAD_LETTER_TOPIC` (default: `dead-letter-topic`).
- Listener: `EventConsumerService.onMessage(Map<String,Object>)` on topic `event-topic` and group `eventbridge-group`.

## Load testing (k6)

A k6 script is provided at `load/k6/eventbridge-ingest.js` with two scenarios:
- `steady_ingest`: Ramps virtual users to drive normal ingest traffic.
- `rate_limited_burst`: Constant arrival rate intended to trigger 429s from rate limiting.
- Thresholds are tuned so 429 responses in the burst scenario do not count as failures.

Prerequisites
- Application running (BASE_URL default: http://localhost:8080)
- External infra (Postgres/Kafka/Redis) up — e.g., via docker-compose.

Run natively on macOS
```bash
brew install k6
BASE_URL=http://localhost:8080 k6 run load/k6/eventbridge-ingest.js
```

Run inside a Podman container (macOS)
```bash
podman run --rm -it \
  -e BASE_URL=http://host.containers.internal:8080 \
  -v "$PWD/load/k6:/scripts:ro" \
  docker.io/grafana/k6 run /scripts/eventbridge-ingest.js
```

Notes
- Ensure requests include `X-Client-Id` if the script does not set it; otherwise the API will return 400.
- `host.containers.internal` resolves to the mac host when running k6 inside Podman.

Interpreting results
- k6 prints scenario metrics and threshold evaluations at the end.
- Success example: all thresholds “met” and checks rate for `rate_limited_burst` above 0.99.

## Testing

Run tests
```bash
./mvnw -q test
```

Notes
- Includes unit tests and integration tests for services, repositories, web layer, and end-to-end paths.
- Test configs: `src/test/resources/application-test*.yml`.

## Project Structure

```
src/main/java/com/manav/eventbridge/
  ├── EventBridgeApplication.java
  ├── config/
  │   ├── GlobalExceptionHandler.java
  │   ├── KafkaConsumerConfig.java
  │   ├── KafkaProducerConfig.java
  │   └── RateLimitFilter.java
  ├── controller/
  │   └── EventController.java
  ├── dto/
  │   ├── EventIngestRequest.java
  │   └── EventIngestResponse.java
  ├── metrics/
  │   ├── MetricsConfig.java
  │   └── MetricsFacade.java
  ├── model/ … (Event, OutboxEvent, enums)
  ├── repository/ … (EventRepository, OutboxEventRepository, etc.)
  └── service/
      ├── EventIngestionService.java
      ├── OutboxPublisherService.java
      ├── EventConsumerService.java
      ├── EventProcessingService.java
      └── RateLimiterService.java
```

## Deployment

- Local stack: `docker-compose.yml` (Kafka KRaft, Postgres, Redis, Prometheus, Grafana, Application).
- Container image: `Dockerfile` (multi-stage, non-root).
- Production guide: `docs/DEPLOYMENT.md` (Kubernetes topology, HPA/KEDA, observability, SLOs, security, CI/CD, runbooks).

---

### Changelog highlights vs initial scaffold
- Added HTTP ingest controller and DTOs with validation.
- Implemented idempotent persistence and transactional outbox.
- Implemented Redis-backed rate limiting with standard headers.
- Added Kafka producer/consumer with DLT and backoff.
- Added Prometheus metrics and configured docker-compose Prometheus + Grafana.
- Added Dockerfile and docker-compose for local orchestration.