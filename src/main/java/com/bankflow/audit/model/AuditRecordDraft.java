package com.bankflow.audit.model;

import java.util.Objects;

public record AuditRecordDraft(
        AuditEventType eventType,
        AuditAggregateType aggregateType,
        Long aggregateId,
        AuditActorType actorType,
        Long actorUserId,
        String metadata
) {

    public AuditRecordDraft {

        Objects.requireNonNull(
                eventType,
                "Event type must not be null"
        );

        Objects.requireNonNull(
                aggregateType,
                "Aggregate type must not be null"
        );

        Objects.requireNonNull(
                aggregateId,
                "Aggregate ID must not be null"
        );

        Objects.requireNonNull(
                actorType,
                "Actor type must not be null"
        );

        if (aggregateId <= 0) {
            throw new IllegalArgumentException(
                    "Aggregate ID must be greater than zero"
            );
        }

        switch (actorType) {

            case USER -> {
                if (actorUserId == null || actorUserId <= 0) {
                    throw new IllegalArgumentException(
                            "USER actor must have a positive user ID"
                    );
                }
            }

            case SYSTEM -> {
                if (actorUserId != null) {
                    throw new IllegalArgumentException(
                            "SYSTEM actor must not have a user ID"
                    );
                }
            }
        }

        if (metadata == null || metadata.isBlank()) {
            throw new IllegalArgumentException(
                    "Metadata must not be null or blank"
            );
        }
    }
}