package com.manav.eventbridge.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.manav.eventbridge.config.GlobalExceptionHandler;
import com.manav.eventbridge.config.RateLimitFilter;
import com.manav.eventbridge.dto.EventIngestRequest;
import com.manav.eventbridge.metrics.MetricsFacade;
import com.manav.eventbridge.model.Event;
import com.manav.eventbridge.model.Status;
import com.manav.eventbridge.service.EventIngestionService;
import com.manav.eventbridge.service.RateLimiterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class EventControllerWebIT {

    private MockMvc mockMvc;
    private EventIngestionService ingestionService;
    private MetricsFacade metrics;
    private RateLimiterService rateLimiter;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setup() {
        ingestionService = mock(EventIngestionService.class);
        metrics = mock(MetricsFacade.class);
        rateLimiter = mock(RateLimiterService.class);

        EventController controller = new EventController(ingestionService, metrics);
        GlobalExceptionHandler advice = new GlobalExceptionHandler(metrics);
        RateLimitFilter filter = new RateLimitFilter(rateLimiter, metrics);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(advice)
                .addFilter(filter)
                .build();
    }

    @Test
    void post_validRequest_returns202() throws Exception {
        // Allow by rate limiter
        when(rateLimiter.check(any())).thenReturn(new RateLimiterService.Result(true, 1, 99, System.currentTimeMillis()/1000 + 30, 100, 60));

        Event saved = new Event();
        saved.setId(UUID.randomUUID());
        saved.setStatus(Status.PENDING);
        when(ingestionService.ingest(any())).thenReturn(saved);

        EventIngestRequest req = new EventIngestRequest();
        req.setEventType("user.created");
        req.setPayload("{\"id\":1}");
        req.setIdempotencyKey("ik-1");

        mockMvc.perform(post("/api/v1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", "c1")
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"));

        verify(metrics, times(1)).incrementReceived();
    }

    @Test
    void post_missingHeader_rejectedByFilter() throws Exception {
        EventIngestRequest req = new EventIngestRequest();
        req.setEventType("user.created");
        req.setPayload("{\"id\":1}");
        req.setIdempotencyKey("ik-1");

        mockMvc.perform(post("/api/v1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("missing X-Client-Id header"));
    }

    @Test
    void post_rateLimited_returns429() throws Exception {
        when(rateLimiter.check(any())).thenReturn(new RateLimiterService.Result(false, 101, 0, System.currentTimeMillis()/1000 + 30, 100, 60));

        EventIngestRequest req = new EventIngestRequest();
        req.setEventType("user.created");
        req.setPayload("{\"id\":1}");
        req.setIdempotencyKey("ik-1");

        mockMvc.perform(post("/api/v1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Client-Id", "c1")
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isTooManyRequests());

        verify(metrics, times(1)).incrementRateLimitRejection();
    }
}
