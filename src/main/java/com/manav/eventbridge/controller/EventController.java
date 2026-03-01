package com.manav.eventbridge.controller;

import com.manav.eventbridge.dto.EventIngestRequest;
import com.manav.eventbridge.dto.EventIngestResponse;
import com.manav.eventbridge.model.Event;
import com.manav.eventbridge.service.EventIngestionService;
import com.manav.eventbridge.metrics.MetricsFacade;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/events")
public class EventController {

    private final EventIngestionService service;
    private final MetricsFacade metrics;

    public EventController(EventIngestionService service, MetricsFacade metrics) {
        this.service = service;
        this.metrics = metrics;
    }

    @PostMapping
    public ResponseEntity<EventIngestResponse> postEvent(@Valid @RequestBody EventIngestRequest request) {
        Event event = service.ingest(request);
        EventIngestResponse response = new EventIngestResponse(event.getId(), event.getStatus());
        metrics.incrementReceived();
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }
}
