package com.bankflow.messaging.repository;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

import java.util.Objects;
import java.util.UUID;

@Repository
public class ProcessedEventRepository {

    private final EntityManager entityManager;

    public ProcessedEventRepository(EntityManager entityManager) {
        this.entityManager = Objects.requireNonNull(entityManager);
    }

    public boolean tryInsert(UUID eventId, String consumerName) {
        Objects.requireNonNull(eventId, "Event ID must not be null");

        if (consumerName == null || consumerName.isBlank()) {
            throw new IllegalArgumentException(
                    "Consumer name must not be blank"
            );
        }

        if (consumerName.length() > 100) {
            throw new IllegalArgumentException(
                    "Consumer name must not exceed 100 characters"
            );
        }
        return entityManager.createNativeQuery(
                        """
                                insert into processed_events
                                (consumer_name, event_id)
                                values (:consumerName, :eventId)
                                on conflict (consumer_name, event_id)
                                do nothing
                                """
                )
                .setParameter("consumerName", consumerName)
                .setParameter("eventId", eventId)
                .executeUpdate() == 1;
    }
}
