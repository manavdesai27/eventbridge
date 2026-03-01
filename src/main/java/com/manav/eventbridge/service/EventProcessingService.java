package com.manav.eventbridge.service;

import com.manav.eventbridge.model.ProcessedMessage;
import com.manav.eventbridge.model.ProcessedStatus;
import com.manav.eventbridge.repository.ProcessedMessageRepository;
import com.manav.eventbridge.metrics.MetricsFacade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class EventProcessingService {

    private static final Logger log = LoggerFactory.getLogger(EventProcessingService.class);

    private final ProcessedMessageRepository processedRepo;
    private final MetricsFacade metrics;

    public EventProcessingService(ProcessedMessageRepository processedRepo,
                                  MetricsFacade metrics) {
        this.processedRepo = processedRepo;
        this.metrics = metrics;
    }

    @Transactional
    public void process(Map<String, Object> message) {
        long start = System.nanoTime();
        try {
            String idempotencyKey = extractIdempotencyKey(message);

            ProcessedMessage marker = new ProcessedMessage();
            marker.setId(UUID.randomUUID());
            marker.setIdempotencyKey(idempotencyKey);
            marker.setStatus(ProcessedStatus.PROCESSING);

            try {
                processedRepo.save(marker);
            } catch (DataIntegrityViolationException e) {
                // Already processed concurrently or before -> skip
                log.info("Skip duplicate message with idempotencyKey={}", idempotencyKey);
                return;
            }

            try {
                // Simulate business logic processing delay (300-700 ms)
                simulateDelay(Duration.ofMillis(ThreadLocalRandom.current().nextLong(300, 701)));

                // Business logic placeholder: add any domain-specific actions here

                marker.setStatus(ProcessedStatus.COMPLETED);
                processedRepo.save(marker);
                // metrics on success
                metrics.incrementProcessed();
                metrics.recordProcessingLatency(Duration.ofNanos(System.nanoTime() - start));
            } catch (RuntimeException ex) {
                marker.setStatus(ProcessedStatus.FAILED);
                String msg = ex.getMessage();
                if (msg != null && msg.length() > 2000) {
                    msg = msg.substring(0, 2000);
                }
                marker.setLastError(msg);
                processedRepo.saveAndFlush(marker); // persist FAILED before rethrowing
                throw ex; // Let Kafka retry per container policy
            }
        } catch (RuntimeException ex) {
            // Count any processing failure (including validation before marker save)
            metrics.incrementFailed();
            metrics.recordProcessingLatency(Duration.ofNanos(System.nanoTime() - start));
            throw ex;
        }
    }

    private String extractIdempotencyKey(Map<String, Object> message) {
        Object val = message.get("idempotencyKey");
        if (val instanceof String s && !s.isBlank()) return s;
        throw new IllegalArgumentException("idempotencyKey is required");
    }

    private void simulateDelay(Duration d) {
        try {
            Thread.sleep(d.toMillis());
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
