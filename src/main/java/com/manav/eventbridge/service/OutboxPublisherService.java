package com.manav.eventbridge.service;

import com.manav.eventbridge.model.OutboxEvent;
import com.manav.eventbridge.model.OutboxStatus;
import com.manav.eventbridge.repository.OutboxEventRepository;
import com.manav.eventbridge.metrics.MetricsFacade;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class OutboxPublisherService {

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final MetricsFacade metrics;

    @Value("${outbox.publisher.topic:event-topic}")
    private String topic;

    @Value("${outbox.publisher.batch-size:50}")
    private int batchSize;

    @Value("${outbox.publisher.max-attempts:10}")
    private int maxAttempts;

    @Value("${outbox.publisher.stale-seconds:60}")
    private int staleSeconds;

    public OutboxPublisherService(OutboxEventRepository outboxEventRepository,
                                  KafkaTemplate<String, Object> kafkaTemplate,
                                  MetricsFacade metrics) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${outbox.publisher.fixed-delay:2000}")
    @Transactional
    public void publishBatch() {
        List<OutboxEvent> toPublish = outboxEventRepository.claimBatch(batchSize, staleSeconds);
        if (toPublish.isEmpty()) {
            return;
        }

        for (OutboxEvent outbox : toPublish) {
            try {
                String key = outbox.getAggregateId().toString();
                Object value = buildMessageValue(outbox);
                // Blocking send per requirements (deterministic handling)
                kafkaTemplate.send(topic, key, value).get();

                outbox.setStatus(OutboxStatus.PUBLISHED);
                outbox.setPublishedAt(Instant.now());
                outbox.setLastError(null);
            } catch (Exception ex) {
                int attempts = outbox.getAttempts() + 1;
                outbox.setAttempts(attempts);
                boolean retryable = attempts < maxAttempts;
                outbox.setStatus(retryable ? OutboxStatus.NEW : OutboxStatus.FAILED);
                String msg = ex.getMessage();
                if (msg != null && msg.length() > 2000) {
                    msg = msg.substring(0, 2000);
                }
                outbox.setLastError(msg);
                // Count every attempt (including the final one that marks FAILED)
                metrics.incrementRetryAttempt();
            }
        }

        outboxEventRepository.saveAll(toPublish);
    }

    private Map<String, Object> buildMessageValue(OutboxEvent outbox) {
        Map<String, Object> value = new HashMap<>();
        value.put("eventId", outbox.getId());
        value.put("aggregateId", outbox.getAggregateId());
        value.put("eventType", outbox.getEventType());
        value.put("payload", outbox.getPayload());
        value.put("occurredAt", outbox.getCreatedAt());
        value.put("idempotencyKey", outbox.getIdempotencyKey());
        return value;
    }
}
