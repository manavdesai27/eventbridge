package com.manav.eventbridge.service;

import com.manav.eventbridge.metrics.MetricsFacade;
import com.manav.eventbridge.model.ProcessedMessage;
import com.manav.eventbridge.model.ProcessedStatus;
import com.manav.eventbridge.repository.ProcessedMessageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class EventProcessingServiceTest {

    private ProcessedMessageRepository repo;
    private MetricsFacade metrics;
    private EventProcessingService service;

    @BeforeEach
    void setUp() {
        repo = mock(ProcessedMessageRepository.class);
        metrics = mock(MetricsFacade.class);
        service = new EventProcessingService(repo, metrics);
    }

    @Test
    void process_happyPath_marksCompleted_andMetrics() {
        Map<String, Object> msg = new HashMap<>();
        msg.put("idempotencyKey", "ik-1");

        // Track statuses at invocation time to avoid issues with mutable instances.
        java.util.List<ProcessedStatus> observed = new java.util.ArrayList<>();
        when(repo.save(any(ProcessedMessage.class))).thenAnswer(inv -> {
            ProcessedMessage pm = inv.getArgument(0);
            observed.add(pm.getStatus());
            return pm;
        });

        service.process(msg);

        assertThat(observed).contains(ProcessedStatus.PROCESSING, ProcessedStatus.COMPLETED);
        verify(metrics, times(1)).incrementProcessed();
        verify(metrics, atLeastOnce()).recordProcessingLatency(any(Duration.class));
    }

    @Test
    void process_duplicateSkips_whenIntegrityViolationOnMarker() {
        Map<String, Object> msg = Map.of("idempotencyKey", "ik-2");
        when(repo.save(any(ProcessedMessage.class))).thenThrow(new DataIntegrityViolationException("dup"));

        service.process(msg);

        // returns silently, no failure metric
        verify(metrics, never()).incrementFailed();
    }

    @Test
    void process_missingIdempotencyKey_throwsAndCountsFailure() {
        Map<String, Object> msg = new HashMap<>();
        assertThatThrownBy(() -> service.process(msg))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idempotencyKey");
        verify(metrics, times(1)).incrementFailed();
    }

    @Test
    void process_runtimeFailure_marksFailedAndRethrows() {
        Map<String, Object> msg = Map.of("idempotencyKey", "ik-3");
        // First save (PROCESSING) succeeds, second save (COMPLETED) throws -> triggers failure branch
        when(repo.save(any(ProcessedMessage.class)))
                .thenAnswer(inv -> inv.getArgument(0))
                .thenThrow(new RuntimeException("boom"));

        assertThatThrownBy(() -> service.process(msg))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("boom");

        // Verify FAILED persisted via saveAndFlush
        verify(repo, atLeastOnce()).saveAndFlush(argThat(pm ->
                pm.getStatus() == ProcessedStatus.FAILED && "ik-3".equals(pm.getIdempotencyKey())
        ));
        // Failure metric counted in outer catch
        verify(metrics, times(1)).incrementFailed();
        verify(metrics, atLeastOnce()).recordProcessingLatency(any(Duration.class));
    }
}
