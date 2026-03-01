package com.manav.eventbridge.dto;

import com.manav.eventbridge.model.Status;

import java.util.UUID;

public class EventIngestResponse {
    private UUID eventId;
    private Status status;

    public EventIngestResponse() {
    }

    public EventIngestResponse(UUID eventId, Status status) {
        this.eventId = eventId;
        this.status = status;
    }

    public UUID getEventId() {
        return eventId;
    }

    public void setEventId(UUID eventId) {
        this.eventId = eventId;
    }

    public Status getStatus() {
        return status;
    }

    public void setStatus(Status status) {
        this.status = status;
    }
}
