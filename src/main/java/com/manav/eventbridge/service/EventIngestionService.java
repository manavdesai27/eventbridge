package com.manav.eventbridge.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.manav.eventbridge.dto.EventIngestRequest;
import com.manav.eventbridge.model.Event;
import com.manav.eventbridge.model.Status;
import com.manav.eventbridge.model.OutboxEvent;
import com.manav.eventbridge.model.OutboxStatus;
import com.manav.eventbridge.repository.OutboxEventRepository;
import com.manav.eventbridge.repository.EventRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class EventIngestionService {

    private final EventRepository eventRepository;
    private final ObjectMapper objectMapper;
    private final OutboxEventRepository outboxEventRepository;

    public EventIngestionService(EventRepository eventRepository,
                                 ObjectMapper objectMapper,
                                 OutboxEventRepository outboxEventRepository) {
        this.eventRepository = eventRepository;
        this.objectMapper = objectMapper;
        this.outboxEventRepository = outboxEventRepository;
    }

    @Transactional
    public Event ingest(EventIngestRequest request) {
        // Idempotency: return existing event if key already seen
        return eventRepository.findByIdempotencyKey(request.getIdempotencyKey())
                .orElseGet(() -> createNewEvent(request));
    }

    private Event createNewEvent(EventIngestRequest request) {
        JsonNode payloadNode = parseJsonPayload(request.getPayload());

        Event event = new Event();
        event.setId(UUID.randomUUID());
        event.setEventType(request.getEventType());
        event.setPayload(payloadNode);
        event.setIdempotencyKey(request.getIdempotencyKey());
        event.setStatus(Status.PENDING);

        try {
            Event saved = eventRepository.save(event);
            // Write to outbox within the same transaction
            OutboxEvent outbox = new OutboxEvent();
            outbox.setId(UUID.randomUUID());
            outbox.setAggregateType("Event");
            outbox.setAggregateId(saved.getId());
            outbox.setEventType(saved.getEventType());
            outbox.setPayload(saved.getPayload());
            outbox.setIdempotencyKey(saved.getIdempotencyKey());
            outbox.setStatus(OutboxStatus.NEW);
            outbox.setAttempts(0);
            outboxEventRepository.save(outbox);
            return saved;
        } catch (DataIntegrityViolationException ex) {
            // Race condition on unique idempotency key: return existing row as idempotent success
            return eventRepository.findByIdempotencyKey(request.getIdempotencyKey())
                    .orElseThrow(() -> ex);
        }
    }

    private JsonNode parseJsonPayload(String payload) {
        try {
            return objectMapper.readTree(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("payload must be valid JSON");
        }
    }
}
