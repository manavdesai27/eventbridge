# Sequence Diagram — Event Ingest to Processing

End-to-end event flow from HTTP ingest through outbox publishing to Kafka consumption and processing.

```mermaid
sequenceDiagram
  autonumber
  participant C as Client
  participant G as Ingress/LB
  participant F as RateLimitFilter
  participant EC as EventController
  participant EI as EventIngestionService
  participant ER as EventRepository
  participant OR as OutboxEventRepository
  participant OP as OutboxPublisherService
  participant K as Kafka (topic)
  participant CS as EventConsumerService
  participant EP as EventProcessingService
  participant PR as ProcessedMessageRepository

  C->>G: POST /events {payload}
  G->>F: Forward request
  alt over limit
    F-->>C: 429 Too Many Requests
  else allowed
    F->>EC: Continue
    EC->>EI: ingest(request)
    EI->>ER: save(Event)
    EI->>OR: save(OutboxEvent NEW)
    EI-->>EC: EventIngestResponse (202 Accepted)
    EC-->>C: 202 Accepted
  end

  par Background publishing
    OP->>OR: poll NEW batch
    OP->>K: produce(key,payload)
    K-->>OP: ack
    OP->>OR: mark SENT / or FAILED (retry/backoff)
  end

  K-->>CS: onMessage(key,payload)
  CS->>EP: process(payload)
  EP->>PR: save(ProcessedMessage)
  CS-->>K: commit offset
  opt failure in consumer
    CS->>K: publish to Dead-Letter Topic
  end
```

Links
- Architecture diagram: ../diagrams/architecture.md
- Class diagram: ../diagrams/class-diagram.md