package com.bankflow.outbox.entity;

import com.bankflow.outbox.domain.OutboxStatus;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "outbox_events")
public class OutboxEventEntity {

    @Id
    private UUID id;

    @Column(
            name = "aggregate_id",
            nullable = false
    )
    private Long aggregateId;

    @Column(
            name = "aggregate_type",
            nullable = false,
            length = 50
    )
    private String aggregateType;

    @Column(
            name = "event_type",
            nullable = false,
            length = 100
    )
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(
            name = "payload",
            nullable = false,
            columnDefinition = "jsonb"
    )
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "status",
            nullable = false,
            length = 20
    )
    private OutboxStatus status;

    @Column(
            name = "created_at",
            nullable = false
    )
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    protected OutboxEventEntity() {}

    public UUID getId() {
        return id;
    }

    public Long getAggregateId() {
        return aggregateId;
    }

    public String getAggregateType() {
        return aggregateType;
    }

    public String getEventType() {
        return eventType;
    }

    public String getPayload() {
        return payload;
    }

    public OutboxStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public static OutboxEventEntity createPending(
            UUID id,
            Long aggregateId,
            String aggregateType,
            String eventType,
            String payload,
            Instant createdAt
    ) {
        Objects.requireNonNull(id, "id cannot be null");
        Objects.requireNonNull(aggregateId, "aggregate id cannot be null");
        Objects.requireNonNull(createdAt, "created at cannot be null");

        if(aggregateType == null || aggregateType.isBlank()) {
            throw new IllegalArgumentException("aggregate type must not be blank");
        }

        if(eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException("event type must not be blank");
        }

        if(payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("payload must not be blank");
        }

        OutboxEventEntity event = new OutboxEventEntity();
        event.id = id;
        event.aggregateId = aggregateId;
        event.aggregateType = aggregateType;
        event.eventType = eventType;
        event.payload = payload;
        event.createdAt = createdAt;

        event.publishedAt = null;
        event.status = OutboxStatus.PENDING;

        return event;
    }
}
