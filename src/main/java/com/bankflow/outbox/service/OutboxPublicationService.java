package com.bankflow.outbox.service;

import com.bankflow.outbox.entity.OutboxEventEntity;
import com.bankflow.outbox.repository.OutboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class OutboxPublicationService {

    private final OutboxRepository outboxRepository;

    public OutboxPublicationService(OutboxRepository outboxRepository) {
        this.outboxRepository = Objects.requireNonNull(outboxRepository);
    }

    @Transactional(readOnly = true)
    public List<OutboxEventEntity> findPendingEvents(int limit) {
        return outboxRepository.findPendingEvents(limit);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public boolean markPublished(UUID eventId, Instant publishedAt) {
        return outboxRepository.markPublished(eventId, publishedAt) == 1;
    }
}
