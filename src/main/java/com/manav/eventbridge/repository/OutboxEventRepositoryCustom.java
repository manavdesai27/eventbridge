package com.manav.eventbridge.repository;

import com.manav.eventbridge.model.OutboxEvent;

import java.util.List;

public interface OutboxEventRepositoryCustom {
    List<OutboxEvent> claimBatch(int batchSize, int staleSeconds);
}
