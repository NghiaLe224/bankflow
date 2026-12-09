
package com.bankflow.messaging;

import com.bankflow.transfer.event.TransferCompletedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Objects;

@Component
public class TransferEventConsumer {

    private static final Logger log =
            LoggerFactory.getLogger(TransferEventConsumer.class);

    private static final int SUPPORTED_SCHEMA_VERSION = 1;

    private final ObjectMapper objectMapper;

    public TransferEventConsumer(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @KafkaListener(
            id = "transfer-event-listener",
            topics = "${bankflow.messaging.transfer-topic}",
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void consume(String message) {

        EventEnvelope envelope =
                deserializeEnvelope(message);

        validateEnvelope(envelope);

        TransferCompletedEvent event =
                deserializePayload(envelope.payload());

        validatePayload(envelope, event);

        log.info(
                "Transfer event consumed: eventId={}, transferId={}, eventType={}",
                envelope.eventId(),
                event.transferId(),
                envelope.eventType()
        );
    }

    private EventEnvelope deserializeEnvelope(String message) {

        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException(
                    "Message must not be blank"
            );
        }

        return objectMapper
                .readerFor(EventEnvelope.class)
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(message);
    }

    private void validateEnvelope(EventEnvelope envelope) {

        if (envelope == null) {
            throw new IllegalArgumentException(
                    "Event envelope must not be null"
            );
        }

        if (envelope.eventId() == null) {
            throw new IllegalArgumentException(
                    "Event ID must not be null"
            );
        }

        if (envelope.aggregateId() == null
                || envelope.aggregateId() <= 0) {
            throw new IllegalArgumentException(
                    "Invalid aggregate ID"
            );
        }

        if (!"TRANSFER".equals(envelope.aggregateType())) {
            throw new IllegalArgumentException(
                    "Unsupported aggregate type"
            );
        }

        if (!"TransferCompleted".equals(envelope.eventType())) {
            throw new IllegalArgumentException(
                    "Unsupported event type"
            );
        }

        if (envelope.schemaVersion() != SUPPORTED_SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "Unsupported schema version"
            );
        }

        if (envelope.createdAt() == null) {
            throw new IllegalArgumentException(
                    "Created at must not be null"
            );
        }

        Instant.parse(envelope.createdAt());

        if (envelope.payload() == null
                || !envelope.payload().isObject()) {
            throw new IllegalArgumentException(
                    "Payload must be a JSON object"
            );
        }
    }

    private TransferCompletedEvent deserializePayload(
            JsonNode payload
    ) {
        return objectMapper.treeToValue(
                payload,
                TransferCompletedEvent.class
        );
    }

    private void validatePayload(
            EventEnvelope envelope,
            TransferCompletedEvent event
    ) {
        if (!Objects.equals(
                envelope.aggregateId(),
                event.transferId()
        )) {
            throw new IllegalArgumentException(
                    "Aggregate ID does not match transfer ID"
            );
        }

        if (event.fromAccountId() == null
                || event.fromAccountId() <= 0) {
            throw new IllegalArgumentException(
                    "Invalid source account ID"
            );
        }

        if (event.toAccountId() == null
                || event.toAccountId() <= 0) {
            throw new IllegalArgumentException(
                    "Invalid destination account ID"
            );
        }

        if (event.fromAccountId().equals(event.toAccountId())) {
            throw new IllegalArgumentException(
                    "Source and destination accounts must differ"
            );
        }

        if (event.amount() == null
                || event.amount().signum() <= 0) {
            throw new IllegalArgumentException(
                    "Amount must be greater than zero"
            );
        }

        if (event.currency() == null) {
            throw new IllegalArgumentException(
                    "Currency must not be null"
            );
        }
    }
}
