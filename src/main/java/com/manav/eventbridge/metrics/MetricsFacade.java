package com.manav.eventbridge.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class MetricsFacade {

    private final Counter eventsReceivedTotal;
    private final Counter eventsProcessedTotal;
    private final Counter eventsFailedTotal;
    private final Counter retryAttemptsTotal;
    private final Counter rateLimitRejectionsTotal;
    private final Timer processingLatencyTimer;

    public MetricsFacade(Counter eventsReceivedTotal,
                         Counter eventsProcessedTotal,
                         Counter eventsFailedTotal,
                         Counter retryAttemptsTotal,
                         Counter rateLimitRejectionsTotal,
                         Timer processingLatencyMs) {
        this.eventsReceivedTotal = eventsReceivedTotal;
        this.eventsProcessedTotal = eventsProcessedTotal;
        this.eventsFailedTotal = eventsFailedTotal;
        this.retryAttemptsTotal = retryAttemptsTotal;
        this.rateLimitRejectionsTotal = rateLimitRejectionsTotal;
        this.processingLatencyTimer = processingLatencyMs;
    }

    public void incrementReceived() {
        eventsReceivedTotal.increment();
    }

    public void incrementProcessed() {
        eventsProcessedTotal.increment();
    }

    public void incrementFailed() {
        eventsFailedTotal.increment();
    }

    public void incrementRetryAttempt() {
        retryAttemptsTotal.increment();
    }

    public void incrementRateLimitRejection() {
        rateLimitRejectionsTotal.increment();
    }

    public void recordProcessingLatency(Duration duration) {
        if (duration != null) {
            processingLatencyTimer.record(duration);
        }
    }
}
