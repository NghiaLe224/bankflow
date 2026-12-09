package com.bankflow.outbox.repository;

import com.bankflow.outbox.entity.OutboxEventEntity;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class OutboxRepository {

    private final EntityManager entityManager;

    public OutboxRepository(EntityManager entityManager) {
        this.entityManager = Objects.requireNonNull(entityManager);
    }

    public void insert(OutboxEventEntity event) {
        if (event == null) {
            throw new IllegalArgumentException("Event must not be null");
        }
        entityManager.persist(event);
    }

    public Optional<OutboxEventEntity> findById(UUID id) {
        OutboxEventEntity event = entityManager.find(OutboxEventEntity.class, id);
        return Optional.ofNullable(event);
    }

    @SuppressWarnings("unchecked")
    public List<OutboxEventEntity> findPendingEvents(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("Limit must be greater than zero");
        }

        return entityManager.createNativeQuery(
                        """
                                   select * from outbox_events
                                   where status = 'PENDING'
                                   order by created_at asc, id asc
                                   limit :limit
                                """,
                        OutboxEventEntity.class
                )
                .setParameter("limit", limit)
                .getResultList();
    }

    public int markPublished(
            UUID eventId,
            Instant publishedAt
    ) {
        Objects.requireNonNull(
                eventId,
                "Event ID must not be null"
        );

        Objects.requireNonNull(
                publishedAt,
                "Published at must not be null"
        );

        return entityManager.createNativeQuery(
                        """
                                update outbox_events
                                set status = 'PUBLISHED', published_at = :publishedAt
                                where id = :eventId
                                and status = 'PENDING'
                                """
                )
                .setParameter("publishedAt", publishedAt)
                .setParameter("eventId", eventId)
                .executeUpdate();
    }

}
