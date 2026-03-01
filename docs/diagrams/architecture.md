# Architecture Diagram — EventBridge

High-level architecture showing API, worker roles (Kafka consumers and outbox publisher), and managed data services.

```mermaid
flowchart TB
  subgraph Edge
    Client[Clients / Ingestors]
    LB[Ingress / L7 Load Balancer]
    Client --> LB
  end

  subgraph App[EventBridge Application]
    direction TB
    RateLimit[RateLimitFilter]
    Controller[EventController]
    SvcIngest[EventIngestionService]
    SvcProcess[EventProcessingService]
    SvcConsumer[EventConsumerService]
    SvcOutbox[OutboxPublisherService]
    RateSrv[RateLimiterService]
    Metrics[MetricsFacade]
    ExHandler[GlobalExceptionHandler]

    LB --> RateLimit --> Controller
    Controller --> SvcIngest
    SvcIngest --> RateSrv
    SvcIngest --> RepoEvent[(EventRepository)]
    SvcIngest --> RepoOutbox[(OutboxEventRepository)]
    SvcProcess --> RepoEvent
    SvcConsumer --> SvcProcess
    SvcConsumer --> RepoProcessed[(ProcessedMessageRepository)]
    SvcOutbox --> RepoOutbox

    ExHandler -. cross-cutting .- Controller
    Metrics -. Prometheus /.actuator\/prometheus .- Controller
    Metrics -. .- SvcIngest
    Metrics -. .- SvcConsumer
    Metrics -. .- SvcOutbox
  end

  subgraph Data[Managed Services]
    DB[(Postgres)]
    Cache[(Redis)]
    Kafka[(Kafka / Confluent / MSK)]
    DLT[(Dead-Letter Topic)]
  end

  RateSrv --> Cache
  RepoEvent --> DB
  RepoOutbox --> DB
  RepoProcessed --> DB
  SvcOutbox -->|Produce| Kafka
  Controller -->|Optionally produce| Kafka
  Kafka -->|Consume| SvcConsumer
  SvcConsumer -->|On failure| DLT
```

Links
- Class diagram: ../diagrams/class-diagram.md
- Sequence diagram (ingest): ../diagrams/sequence-ingest.md