package com.bankflow.outbox.repository;

import com.bankflow.outbox.entity.OutboxEventEntity;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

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

}
