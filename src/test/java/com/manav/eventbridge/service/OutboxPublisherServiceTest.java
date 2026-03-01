package com.manav.eventbridge.service;

import com.manav.eventbridge.metrics.MetricsFacade;
import com.manav.eventbridge.model.OutboxEvent;
import com.manav.eventbridge.model.OutboxStatus;
import com.manav.eventbridge.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OutboxPublisherServiceTest {

    private OutboxEventRepository repo;
    private KafkaTemplate<String, Object> kafka;
    private MetricsFacade metrics;
    private OutboxPublisherService service;

    @BeforeEach
    void setUp() {
        repo = mock(OutboxEventRepository.class);
        kafka = mock(KafkaTemplate.class);
        metrics = mock(MetricsFacade.class);
        service = new OutboxPublisherService(repo, kafka, metrics);
        ReflectionTestUtils.setField(service, "topic", "event-topic");
        ReflectionTestUtils.setField(service, "batchSize", 10);
        ReflectionTestUtils.setField(service, "maxAttempts", 3);
        ReflectionTestUtils.setField(service, "staleSeconds", 5);
    }

    @Test
    void publishBatch_noItems_noSends() {
        when(repo.claimBatch(10, 5)).thenReturn(Collections.emptyList());
        service.publishBatch();
        verifyNoInteractions(kafka);
        verify(repo, never()).saveAll(anyList());
    }

    @Test
    void publishBatch_success_setsPublishedAndPersists() throws Exception {
        OutboxEvent o = new OutboxEvent();
        o.setId(UUID.randomUUID());
        o.setAggregateId(UUID.randomUUID());
        o.setEventType("user.created");
        o.setStatus(OutboxStatus.IN_PROGRESS);

        when(repo.claimBatch(10, 5)).thenReturn(List.of(o));
        when(kafka.send(anyString(), anyString(), any())).thenReturn(CompletableFuture.completedFuture(null));

        service.publishBatch();

        ArgumentCaptor<List<OutboxEvent>> captor = ArgumentCaptor.forClass(List.class);
        verify(repo).saveAll(captor.capture());
        OutboxEvent updated = captor.getValue().getFirst();
        assertThat(updated.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(updated.getPublishedAt()).isNotNull();
    }

    @Test
    void publishBatch_failure_incrementsAttempts_andRetriesUntilMax() {
        OutboxEvent o = new OutboxEvent();
        o.setId(UUID.randomUUID());
        o.setAggregateId(UUID.randomUUID());
        o.setEventType("user.created");
        o.setStatus(OutboxStatus.IN_PROGRESS);
        o.setAttempts(1);

        when(repo.claimBatch(10, 5)).thenReturn(List.of(o));
        when(kafka.send(anyString(), anyString(), any())).thenThrow(new RuntimeException("kafka down"));

        service.publishBatch();

        ArgumentCaptor<List<OutboxEvent>> captor = ArgumentCaptor.forClass(List.class);
        verify(repo).saveAll(captor.capture());
        OutboxEvent updated = captor.getValue().getFirst();
        assertThat(updated.getAttempts()).isEqualTo(2);
        assertThat(updated.getStatus()).isEqualTo(OutboxStatus.NEW);
        verify(metrics, times(1)).incrementRetryAttempt();
    }
}
