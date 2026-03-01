package com.manav.eventbridge.repository;

import com.manav.eventbridge.model.ProcessedMessage;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ProcessedMessageRepository extends JpaRepository<ProcessedMessage, UUID> {
    Optional<ProcessedMessage> findByIdempotencyKey(String idempotencyKey);
}
