# Deployment Guide — EventBridge (Spring Boot 3, Kafka, Postgres, Redis)

This document describes a scalable, production-ready deployment of EventBridge using Kubernetes, managed data services, and cloud-native observability. It includes architecture diagrams and implementation guidance for developers and operators.

Contents
- Summary
- Architecture
  - System Context (Mermaid)
  - Kubernetes Topology (Mermaid)
- Target Runtime
- Container and Runtime Settings
- Kubernetes Resources
- Autoscaling
- Data Layer (Kafka, Postgres, Redis)
- Observability and SLOs
- Security and Networking
- CI/CD and GitOps
- Capacity Planning and Cost Controls
- Configuration Matrix (maps to application.yml)
- Operational Runbooks (brief)
- Next Steps

---

Summary
- Target platform: Kubernetes (EKS/GKE/AKS) for HA and horizontal scalability.
- Separation of concerns:
  - API pods (stateless web).
  - Consumer pods (Kafka processing).
  - Outbox Publisher pods (batch publisher).
- Managed data plane:
  - Kafka (Confluent Cloud/MSK).
  - Postgres (RDS/Aurora/Cloud SQL).
  - Redis (ElastiCache/Memorystore).
- Autoscaling:
  - HPA for API tier (CPU/custom metrics).
  - KEDA for Kafka consumers/publisher (consumer lag).
- Observability: Prometheus/Grafana, centralized logging, tracing via OpenTelemetry.
- Delivery: CI/CD builds and deploys with Helm/Kustomize; GitOps via Argo CD.

---

Architecture

System Context (Mermaid)
```mermaid
flowchart LR
  client[Clients / Ingestors] --> lb[Ingress / L7 Load Balancer]
  lb --> api[API Pods (Spring Boot Web)]
  api -->|HTTP/JSON| svc[ClusterIP Service]
  api -->|JDBC| db[(Managed Postgres)]
  api -->|Cache| redis[(Managed Redis)]
  api -->|Produce| kafka[(Managed Kafka)]

  kafka --> consumers[Consumer Pods (Spring Boot Worker)]
  consumers -->|Update| db
  consumers -->|DLQ| dlt[Dead-Letter Topic]

  outboxPub[Outbox Publisher Pods] -->|Read Outbox table| db
  outboxPub -->|Produce| kafka

  api -. metrics .-> prom[Prometheus]
  consumers -. metrics .-> prom
  outboxPub -. metrics .-> prom
  prom --> grafana[Grafana Dashboards]
  api -. logs .-> logs[Centralized Logs]
  consumers -. logs .-> logs
  outboxPub -. logs .-> logs
```

Kubernetes Topology (Mermaid)
```mermaid
graph TD
  subgraph Cloud
    subgraph K8s[Kubernetes Cluster]
      subgraph NS[Namespace: eventbridge]
        ingress[Ingress (TLS/WAF)] --> svcAPI[Service: eventbridge-api]
        svcAPI --> api1[Deployment: api - Pod 1]
        svcAPI --> api2[Deployment: api - Pod 2]
        hpa[HPA (API CPU/P95 latency)]

        keda[KEDA Operator]
        consDep[Deployment: consumers]
        consDep --> c1[Pod c1]
        consDep --> c2[Pod c2]
        scaledObj[KEDA ScaledObject (Kafka lag)]

        outboxDep[Deployment: outbox-publisher]
        outboxDep --> o1[Pod o1]

        promOp[Prometheus Operator] --> sm[ServiceMonitor/PodMonitor]
        fb[Fluent Bit DaemonSet] --> logSink[Logs Backend]
      end
    end

    rds[(Postgres RDS/Aurora)]
    redis[(Redis ElastiCache)]
    kafka[(Kafka: MSK/Confluent Cloud)]
  end

  api1 --> rds
  api2 --> rds
  api1 --> redis
  api2 --> redis
  api1 --> kafka
  api2 --> kafka
  c1 --> rds
  c2 --> rds
  o1 --> rds
  c1 --> kafka
  c2 --> kafka
  o1 --> kafka
```

---

Target Runtime
- Primary recommendation: Kubernetes on managed cloud (EKS/GKE/AKS).
- Alternative: AWS ECS Fargate or Cloud Run Jobs for workers; works but K8s/KEDA provides better control for Kafka consumer scaling.
- Use separate Deployments by responsibility:
  - api: web server (stateless), exposed via Ingress.
  - consumers: Kafka consumers only (no web).
  - outbox-publisher: background publisher (continuous or CronJob).

---

Container and Runtime Settings
- Use existing multi-stage Dockerfile (non-root). Add container-aware JVM flags via JAVA_OPTS:
  - -XX:InitialRAMPercentage=50
  - -XX:MaxRAMPercentage=75
  - -XX:MaxMetaspaceSize=256m
  - -Duser.timezone=UTC
- Enable Spring probes:
  - management.health.probes.enabled=true
  - Results in /actuator/health/liveness and /actuator/health/readiness
- Worker role (consumers/publisher) – disable web server:
  - -Dspring.main.web-application-type=none
  - Or add a dedicated “worker” Spring profile to conditionally start only consumer/publisher beans.

---

Kubernetes Resources
- Deployments
  - api:
    - replicas: start with 3 (min 2 spread across AZs).
    - requests: cpu: 250m, memory: 512Mi; limits: cpu: 1, memory: 1–2Gi (tune by baseline).
    - readinessProbe: HTTP GET /actuator/health/readiness (or /actuator/health).
    - livenessProbe: HTTP GET /actuator/health/liveness.
  - consumers:
    - replicas: start with 1–2; disabled web server.
    - resources tuned for CPU/memory; graceful shutdown to commit offsets.
  - outbox-publisher:
    - similar to consumers; run continuous or as CronJob depending on workload.
- Services/Ingress
  - ClusterIP Service for API; Ingress Controller (ALB/Nginx) with TLS and optional WAF.
- Config and Secrets
  - ConfigMaps for non-secrets.
  - Secrets or External Secrets Operator backed by cloud Secret Manager for DB/Kafka/Redis credentials.
- Availability and placement
  - PodDisruptionBudgets (PDBs).
  - topologySpreadConstraints and anti-affinity to distribute across zones.
- Network Policies
  - Restrict east-west traffic and egress to required endpoints.

---

Autoscaling
- API tier: Horizontal Pod Autoscaler (HPA)
  - Scale on CPU utilization target ~60–70%.
  - Optional: custom metrics (RPS, P95 latency) via Prometheus Adapter.
  - Example:
    ```yaml
    apiVersion: autoscaling/v2
    kind: HorizontalPodAutoscaler
    metadata:
      name: eventbridge-api
    spec:
      scaleTargetRef:
        apiVersion: apps/v1
        kind: Deployment
        name: api
      minReplicas: 3
      maxReplicas: 20
      metrics:
        - type: Resource
          resource:
            name: cpu
            target:
              type: Utilization
              averageUtilization: 65
    ```
- Kafka consumers/outbox: KEDA (Kafka lag)
  - Scale on consumer group lag; cap max replicas to topic partitions (or a budgeted cap).
  - Allow minReplicas: 0–1 to save cost during idle.
  - Example:
    ```yaml
    apiVersion: keda.sh/v1alpha1
    kind: ScaledObject
    metadata:
      name: eventbridge-consumers
    spec:
      scaleTargetRef:
        name: consumers
      minReplicaCount: 0
      maxReplicaCount: 20
      triggers:
        - type: kafka
          metadata:
            bootstrapServers: kafka-bootstrap:9092
            consumerGroup: eventbridge-group
            topic: event-topic
            lagThreshold: "5000"
            activationLagThreshold: "100"
    ```

---

Data Layer (Scalability & Resiliency)
- Kafka
  - Managed service: Confluent Cloud or AWS MSK.
  - Producer idempotence enabled by default (acks=all, enable.idempotence=true).
  - Partition count sized to desired consumer parallelism (max replicas ≈ partitions).
  - Monitor consumer lag and DLT growth; enforce retention and compaction policies as needed.
- Postgres
  - Managed HA (RDS/Aurora/Cloud SQL) with multi-AZ, automated backups, PITR.
  - Connection pooling:
    - Hikari pool: lower per-replica values to avoid exhausting DB connections (API: 10–20; workers: 5–10).
    - Consider RDS Proxy/pgBouncer to smooth bursts.
  - Outbox:
    - Index on status, created_at; batch publisher with backoff and idempotency.
    - Archive/partition at high volumes.
- Redis
  - Managed Redis with cluster mode and replicas; enable TLS and AUTH.
  - Define key TTLs (e.g., for rate-limiter) and eviction policy (e.g., allkeys-lru).
  - Monitor memory/evictions.

---

Observability and SLOs
- Metrics
  - Micrometer Prometheus registry already included; scrape /actuator/prometheus.
  - In K8s, use Prometheus Operator (ServiceMonitor/PodMonitor).
  - Dashboards for golden signals: RPS, latency (P50/P95/P99), error rate, saturation (CPU/mem/threads), consumer lag, DLT rate, DB pool usage, GC.
- Logging
  - Fluent Bit/Vector DaemonSet to central logs (CloudWatch/Stackdriver/OpenSearch).
  - Prefer JSON log layout for structured queries.
- Tracing
  - OpenTelemetry SDK (Spring Boot 3.x compatible) → OTEL Collector → Jaeger/Tempo/X-Ray/Cloud Trace.
- Example SLOs and Alerts
  - Availability: 99.9% monthly.
  - Latency: API P95 < 200ms.
  - Error rate: < 0.5% 5xx.
  - Kafka consumer lag: sustained lag above threshold.
  - DB connection saturation > 85%; DLT growth spikes; GC pauses.

---

Security and Networking
- TLS everywhere; Ingress TLS via ACM/Cert-Manager.
- Secrets via K8s Secrets/External Secrets backed by cloud Secret Manager; apply least-privilege RBAC.
- IAM Roles for Service Accounts (IRSA/Workload Identity) for cloud access.
- NetworkPolicies for namespace-level isolation.
- Edge protections: WAF/DDoS, rate limiting at LB level (complements app-level rate limiting).

---

CI/CD and GitOps
- CI Pipeline (example stages)
  - Build and test: `./mvnw -B verify`
  - Build images (multi-arch if needed): `docker buildx build -t REGISTRY/eventbridge:$GIT_SHA -t REGISTRY/eventbridge:latest .`
  - Security scans: Trivy/Snyk (image and dependency).
  - Push to registry.
  - Deploy via Helm/Kustomize:
    - `helm upgrade --install eventbridge charts/eventbridge -f values/prod.yaml --set image.tag=$GIT_SHA`
- GitOps (recommended)
  - Argo CD watches main branch and syncs manifests.
  - Argo Rollouts for canary/blue-green with metrics-based promotion gates.

---

Capacity Planning and Cost Controls
- Rightsizing
  - Set realistic requests/limits; enable VPA in recommend mode to guide adjustments.
- Elasticity
  - KEDA minReplicaCount=0 for idle consumers; scheduled scale-down during off-peak windows.
- Managed autoscaling
  - Aurora Serverless v2, Confluent auto-scaling tiers.
- Budgets and retention
  - Set cost budgets/alerts; apply retention on Kafka topics, logs, and metrics to manage spend.

---

Configuration Matrix (maps to application.yml)
- SERVER_PORT (default 8080)
- DB_URL / DB_USERNAME / DB_PASSWORD
- DB_MAX_POOL_SIZE / DB_MIN_IDLE / DB_CONNECTION_TIMEOUT_MS / DB_IDLE_TIMEOUT_MS / DB_MAX_LIFETIME_MS
- REDIS_HOST / REDIS_PORT / REDIS_PASSWORD
- KAFKA_BOOTSTRAP_SERVERS / KAFKA_CONSUMER_GROUP_ID
- KAFKA_DEAD_LETTER_TOPIC
- OUTBOX_PUBLISHER_TOPIC / OUTBOX_PUBLISHER_BATCH_SIZE / OUTBOX_PUBLISHER_MAX_ATTEMPTS / OUTBOX_PUBLISHER_FIXED_DELAY / OUTBOX_PUBLISHER_STALE_SECONDS
- MANAGEMENT_ENDPOINTS / HEALTH_DETAILS
- LOG_LEVEL_ROOT
- JAVA_OPTS (see container settings section)

---

Operational Runbooks (brief)
- Kafka topic/partition changes
  - Update partition count to increase consumer parallelism; keep ScaledObject maxReplicas ≤ partitions.
- Draining consumers on deploy
  - Ensure graceful shutdown and adequate `spring.lifecycle.timeout-per-shutdown-phase` (e.g., 30s–60s); confirm offsets committed.
- Postgres migrations
  - Execute via CI/CD pre-deploy step; monitor locks, connection counts, and long-running transactions.
- Dead-letter handling
  - Reprocess DLT with bounded batch size and circuit breakers; monitor DLQ throughput and error rates.
- Incident response
  - Check HPA/KEDA status, consumer lag dashboards, DB metrics (connections/locks), API error rates, and Redis memory/evictions.

---

Next Steps
1) Choose cloud provider and managed Kafka (MSK vs Confluent Cloud).
2) Create Helm chart/Kustomize overlays with three Deployments (api, consumers, outbox) + Service/Ingress + HPA + KEDA + PDB + NetworkPolicies + ServiceMonitor.
3) Wire CI/CD for build/scan/deploy and bootstrap GitOps (Argo CD).
4) Provision infra with Terraform (EKS/ECR + RDS + ElastiCache + MSK/Confluent + VPC + IAM/IRSA).

---
Diagrams
- Architecture: ./diagrams/architecture.md
- Class diagram: ./diagrams/class-diagram.md
- Sequence (ingest): ./diagrams/sequence-ingest.md

References
- Spring Boot Actuator: probes and Prometheus endpoint (/actuator/prometheus).
- KEDA Kafka Scaler: scale on consumer group lag.
- Micrometer + Prometheus Operator: ServiceMonitor/PodMonitor integration.
- Argo CD and Argo Rollouts for GitOps and progressive delivery.
