package com.manav.eventbridge.repository;

import com.manav.eventbridge.model.OutboxEvent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class OutboxEventRepositoryImpl implements OutboxEventRepositoryCustom {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @Transactional
    public List<OutboxEvent> claimBatch(int batchSize, int staleSeconds) {
        String sql = """
            WITH cte AS (
                SELECT id
                FROM outbox_events
                WHERE status = 'NEW'
                   OR (status = 'IN_PROGRESS' AND updated_at < now() - make_interval(secs := :staleSeconds))
                ORDER BY created_at
                FOR UPDATE SKIP LOCKED
                LIMIT :batchSize
            )
            UPDATE outbox_events o
            SET status = 'IN_PROGRESS'
            FROM cte
            WHERE o.id = cte.id
            RETURNING o.*
            """;

        @SuppressWarnings("unchecked")
        List<OutboxEvent> claimed = entityManager
                .createNativeQuery(sql, OutboxEvent.class)
                .setParameter("batchSize", batchSize)
                .setParameter("staleSeconds", staleSeconds)
                .getResultList();
        return claimed;
    }
}
