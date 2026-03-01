package com.manav.eventbridge.dto;

import jakarta.validation.constraints.NotBlank;

public class EventIngestRequest {

    @NotBlank
    private String eventType;

    @NotBlank
    private String payload;

    @NotBlank
    private String idempotencyKey;

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }
}
