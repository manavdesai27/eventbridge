# Class Diagram — EventBridge

Domain entities, repositories, services, controllers, and cross-cutting components.

```mermaid
classDiagram
  %% ===== Entities =====
  class Event {
    +Long id
    +String type
    +String payload
    +Status status
    +Instant createdAt
    +Instant updatedAt
  }

  class OutboxEvent {
    +Long id
    +String topic
    +String key
    +String payload
    +OutboxStatus status
    +int attempts
    +Instant createdAt
    +Instant updatedAt
  }

  class ProcessedMessage {
    +Long id
    +String key
    +String payload
    +ProcessedStatus status
    +Instant processedAt
  }

  %% ===== Repositories =====
  class EventRepository {
    <<interface>>
    +save(Event)
    +findById(Long)
  }

  class OutboxEventRepository {
    <<interface>>
    +save(OutboxEvent)
    +findBatchByStatus(status, limit)
    +markSent(ids)
    +markFailed(ids)
  }

  class ProcessedMessageRepository {
    <<interface>>
    +save(ProcessedMessage)
  }

  %% ===== DTOs =====
  class EventIngestRequest {
    +String type
    +Map payload
  }

  class EventIngestResponse {
    +String id
    +String status
  }

  %% ===== Services & Controller =====
  class EventController {
    +POST /events(EventIngestRequest): Response
  }

  class EventIngestionService {
    +ingest(EventIngestRequest): EventIngestResponse
  }

  class EventProcessingService {
    +process(Map payload): void
  }

  class EventConsumerService {
    +onMessage(Map payload): void
  }

  class OutboxPublisherService {
    +publishBatch(): void
  }

  class RateLimiterService {
    +checkAndConsume(key): boolean
  }

  class MetricsFacade {
    +recordIngest()
    +recordPublish()
    +recordConsume()
  }

  %% ===== Config / Infra-facing =====
  class KafkaProducerConfig
  class KafkaConsumerConfig
  class RateLimitFilter
  class GlobalExceptionHandler

  %% ===== Relationships =====
  EventController --> EventIngestionService
  EventIngestionService --> EventRepository
  EventIngestionService --> OutboxEventRepository
  EventIngestionService --> RateLimiterService
  EventProcessingService --> EventRepository
  EventConsumerService --> EventProcessingService
  EventConsumerService --> ProcessedMessageRepository
  OutboxPublisherService --> OutboxEventRepository

  EventRepository --> Event
  OutboxEventRepository --> OutboxEvent
  ProcessedMessageRepository --> ProcessedMessage

  KafkaProducerConfig ..> OutboxPublisherService : provides KafkaTemplate
  KafkaConsumerConfig ..> EventConsumerService : @KafkaListener
  RateLimitFilter ..> EventController : pre-handle
  GlobalExceptionHandler ..> EventController : @ControllerAdvice
  MetricsFacade ..> EventController
  MetricsFacade ..> EventIngestionService
  MetricsFacade ..> OutboxPublisherService
  MetricsFacade ..> EventConsumerService
```

Links
- Architecture diagram: ../diagrams/architecture.md
- Sequence diagram (ingest): ../diagrams/sequence-ingest.md