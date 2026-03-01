package com.manav.eventbridge.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.boot.actuate.autoconfigure.metrics.MeterRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class MetricsConfig {

    @Bean
    public MeterRegistryCustomizer<MeterRegistry> commonTagsCustomizer() {
        return registry -> registry.config()
                .commonTags("app", "eventbridge")
                .meterFilter(MeterFilter.denyNameStartsWith("jvm.threads.daemon")); // example noise filter
    }

    @Bean
    public Counter eventsReceivedTotal(MeterRegistry registry) {
        return Counter.builder("events_received_total")
                .description("Number of events received via HTTP ingestion")
                .register(registry);
    }

    @Bean
    public Counter eventsProcessedTotal(MeterRegistry registry) {
        return Counter.builder("events_processed_total")
                .description("Number of events processed successfully")
                .register(registry);
    }

    @Bean
    public Counter eventsFailedTotal(MeterRegistry registry) {
        return Counter.builder("events_failed_total")
                .description("Number of events that failed during ingestion or processing")
                .register(registry);
    }

    @Bean
    public Counter retryAttemptsTotal(MeterRegistry registry) {
        return Counter.builder("retry_attempts_total")
                .description("Total retry attempts made while publishing outbox events")
                .register(registry);
    }

    @Bean
    public Counter rateLimitRejectionsTotal(MeterRegistry registry) {
        return Counter.builder("rate_limit_rejections_total")
                .description("Requests rejected due to rate limiting (HTTP 429)")
                .register(registry);
    }

    @Bean
    public Timer processingLatencyMs(MeterRegistry registry) {
        return Timer.builder("processing_latency_ms")
                .description("Processing latency in milliseconds")
                .publishPercentileHistogram(true)
                .publishPercentiles(0.95, 0.99)
                .minimumExpectedValue(Duration.ofMillis(1))
                .maximumExpectedValue(Duration.ofSeconds(30))
                .register(registry);
    }
}
