package com.bankflow.messaging;

import tools.jackson.databind.JsonNode;

import java.util.UUID;

public record EventEnvelope(
        UUID eventId,
        Long aggregateId,
        String aggregateType,
        String eventType,
        int schemaVersion,
        String createdAt,
        JsonNode payload
) {
}
