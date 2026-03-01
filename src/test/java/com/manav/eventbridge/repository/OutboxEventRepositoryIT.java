package com.manav.eventbridge.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.manav.eventbridge.EventBridgeApplication;
import com.manav.eventbridge.model.OutboxEvent;
import com.manav.eventbridge.model.OutboxStatus;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = EventBridgeApplication.class)
@ActiveProfiles("test-external")
@Transactional
class OutboxEventRepositoryIT {

    @Autowired
    OutboxEventRepository outboxRepo;

    @Autowired
    EntityManager em;

    private static OutboxEvent newOutbox(ObjectNode payload) {
        OutboxEvent o = new OutboxEvent();
        o.setId(UUID.randomUUID());
        o.setAggregateType("Event");
        o.setAggregateId(UUID.randomUUID());
        o.setEventType("user.created");
        o.setPayload(payload);
        o.setIdempotencyKey(UUID.randomUUID().toString());
        o.setStatus(OutboxStatus.NEW);
        o.setAttempts(0);
        return o;
    }

    @Test
    void claimBatch_picksOldestNEW_limitedByBatchSize() {
        ObjectMapper mapper = new ObjectMapper();
        OutboxEvent a = newOutbox(mapper.createObjectNode().put("i", 1));
        OutboxEvent b = newOutbox(mapper.createObjectNode().put("i", 2));
        em.persist(a);
        em.persist(b);
        em.flush();
        em.clear();

        List<OutboxEvent> claimed = outboxRepo.claimBatch(1, 60);
        assertThat(claimed).hasSize(1);
        // first row by created_at should be marked IN_PROGRESS and returned
        OutboxEvent fresh = em.find(OutboxEvent.class, claimed.getFirst().getId());
        assertThat(fresh.getStatus()).isEqualTo(OutboxStatus.IN_PROGRESS);
    }

    @Test
    void claimBatch_reclaimsStaleInProgress() {
        ObjectMapper mapper = new ObjectMapper();
        OutboxEvent o = newOutbox(mapper.createObjectNode().put("x", 1));
        em.persist(o);
        em.flush();
        em.clear();

        // First claim -> IN_PROGRESS
        List<OutboxEvent> first = outboxRepo.claimBatch(10, 1);
        assertThat(first).hasSize(1);
        OutboxEvent fresh1 = em.find(OutboxEvent.class, first.getFirst().getId());
        assertThat(fresh1.getStatus()).isEqualTo(OutboxStatus.IN_PROGRESS);

        // Make it stale by moving updated_at 2 minutes back
        em.createNativeQuery("update outbox_events set updated_at = now() - interval '120 seconds' where id = :id")
                .setParameter("id", o.getId())
                .executeUpdate();
        em.clear();

        List<OutboxEvent> second = outboxRepo.claimBatch(10, 60);
        assertThat(second).hasSize(1);
        OutboxEvent fresh2 = em.find(OutboxEvent.class, second.getFirst().getId());
        assertThat(fresh2.getId()).isEqualTo(o.getId());
        assertThat(fresh2.getStatus()).isEqualTo(OutboxStatus.IN_PROGRESS);
    }
}
