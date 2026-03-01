package com.manav.eventbridge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.manav.eventbridge.dto.EventIngestRequest;
import com.manav.eventbridge.model.Event;
import com.manav.eventbridge.model.OutboxEvent;
import com.manav.eventbridge.model.OutboxStatus;
import com.manav.eventbridge.model.Status;
import com.manav.eventbridge.repository.EventRepository;
import com.manav.eventbridge.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class EventIngestionServiceTest {

    private EventRepository eventRepository;
    private OutboxEventRepository outboxRepository;
    private ObjectMapper objectMapper;
    private EventIngestionService service;

    @BeforeEach
    void setUp() {
        eventRepository = mock(EventRepository.class);
        outboxRepository = mock(OutboxEventRepository.class);
        objectMapper = new ObjectMapper();
        service = new EventIngestionService(eventRepository, objectMapper, outboxRepository);
    }

    @Test
    void ingest_createsEventAndOutbox_whenNotSeen() {
        EventIngestRequest req = new EventIngestRequest();
        req.setEventType("user.created");
        req.setPayload("{\"id\":1}");
        req.setIdempotencyKey("k1");
        when(eventRepository.findByIdempotencyKey("k1")).thenReturn(Optional.empty());

        ArgumentCaptor<Event> eventCaptor = ArgumentCaptor.forClass(Event.class);
        when(eventRepository.save(eventCaptor.capture())).thenAnswer(inv -> {
            Event e = eventCaptor.getValue();
            e.setId(UUID.randomUUID());
            return e;
        });

        Event saved = service.ingest(req);

        assertThat(saved.getStatus()).isEqualTo(Status.PENDING);
        verify(outboxRepository, times(1)).save(any(OutboxEvent.class));
    }

    @Test
    void ingest_returnsExisting_whenAlreadyProcessed() {
        Event existing = new Event();
        existing.setId(UUID.randomUUID());
        existing.setIdempotencyKey("k2");
        existing.setStatus(Status.PENDING);

        when(eventRepository.findByIdempotencyKey("k2")).thenReturn(Optional.of(existing));

        EventIngestRequest req = new EventIngestRequest();
        req.setEventType("user.created");
        req.setPayload("{\"id\":2}");
        req.setIdempotencyKey("k2");
        Event result = service.ingest(req);

        assertThat(result).isSameAs(existing);
        verify(eventRepository, never()).save(any());
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void ingest_handlesRaceOnIdempotencyKey() {
        EventIngestRequest req = new EventIngestRequest();
        req.setEventType("user.created");
        req.setPayload("{\"id\":3}");
        req.setIdempotencyKey("k3");
        when(eventRepository.findByIdempotencyKey("k3")).thenReturn(Optional.empty())
                .thenReturn(Optional.of(new Event()));

        when(eventRepository.save(any())).thenThrow(new DataIntegrityViolationException("dup"));

        Event result = service.ingest(req);
        assertThat(result).isNotNull();
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void ingest_rejectsInvalidJson() {
        EventIngestRequest req = new EventIngestRequest();
        req.setEventType("t");
        req.setPayload("not-json");
        req.setIdempotencyKey("k4");
        assertThatThrownBy(() -> service.ingest(req))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("valid JSON");
        verifyNoInteractions(outboxRepository);
    }
}
