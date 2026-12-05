package com.bankflow.outbox.service;

import com.bankflow.outbox.entity.OutboxEventEntity;
import com.bankflow.outbox.repository.OutboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
public class OutboxService {

    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    public OutboxService(
            OutboxRepository outboxRepository,
            ObjectMapper objectMapper
    ) {
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(
            Long aggregateId,
            String aggregateType,
            String eventType,
            Object eventPayload
    ) {
        Objects.requireNonNull(
                eventPayload,
                "event payload must not be null"
        );

        UUID eventId = UUID.randomUUID();

        String payload =
                objectMapper.writeValueAsString(eventPayload);

        OutboxEventEntity event =
                OutboxEventEntity.createPending(
                        eventId,
                        aggregateId,
                        aggregateType,
                        eventType,
                        payload,
                        Instant.now()
                );

        outboxRepository.insert(event);
    }
}