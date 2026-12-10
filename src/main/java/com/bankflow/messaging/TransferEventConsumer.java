
package com.bankflow.messaging;

import com.bankflow.common.exception.InvalidEventException;
import com.bankflow.messaging.service.TransferEventProcessingService;
import com.bankflow.transfer.event.TransferCompletedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.exc.MismatchedInputException;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;

@Component
public class TransferEventConsumer {

    private static final Logger log =
            LoggerFactory.getLogger(TransferEventConsumer.class);

    private static final int SUPPORTED_SCHEMA_VERSION = 1;

    private final ObjectMapper objectMapper;
    private final TransferEventProcessingService transferEventProcessingService;

    public TransferEventConsumer(
            ObjectMapper objectMapper,
            TransferEventProcessingService transferEventProcessingService
    ) {
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.transferEventProcessingService = Objects.requireNonNull(transferEventProcessingService);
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

        boolean processed = transferEventProcessingService.process(envelope, event);

        if (processed) {
            log.info(
                    "Transfer event processed: eventId={}, transferId={}, eventType={}",
                    envelope.eventId(),
                    event.transferId(),
                    envelope.eventType()
            );
        } else {
            log.info(
                    "Duplicate transfer event skipped: eventId={}, transferId={}, eventType={}",
                    envelope.eventId(),
                    event.transferId(),
                    envelope.eventType()
            );
        }

    }

    private EventEnvelope deserializeEnvelope(String message) {

        if (message == null || message.isBlank()) {
            throw new InvalidEventException(
                    "Message must not be blank"
            );
        }

        try {
            return objectMapper.readerFor(EventEnvelope.class)
                    .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(message);

        } catch (StreamReadException | MismatchedInputException e) {
            throw new InvalidEventException(
                    "Could not deserialize event envelope",
                    e
            );
        }
    }

    private void validateEnvelope(EventEnvelope envelope) {

        if (envelope == null) {
            throw new InvalidEventException(
                    "Event envelope must not be null"
            );
        }

        if (envelope.eventId() == null) {
            throw new InvalidEventException(
                    "Event ID must not be null"
            );
        }

        if (envelope.aggregateId() == null
                || envelope.aggregateId() <= 0) {
            throw new InvalidEventException(
                    "Invalid aggregate ID"
            );
        }

        if (!"TRANSFER".equals(envelope.aggregateType())) {
            throw new InvalidEventException(
                    "Unsupported aggregate type"
            );
        }

        if (!"TransferCompleted".equals(envelope.eventType())) {
            throw new InvalidEventException(
                    "Unsupported event type"
            );
        }

        if (envelope.schemaVersion() != SUPPORTED_SCHEMA_VERSION) {
            throw new InvalidEventException(
                    "Unsupported schema version"
            );
        }

        if (envelope.createdAt() == null) {
            throw new InvalidEventException(
                    "Created at must not be null"
            );
        }

        try {
            Instant.parse(envelope.createdAt());
        } catch (DateTimeParseException e) {
            throw new InvalidEventException(
                    "Invalid createdAt timestamp",
                    e
            );
        }

        if (envelope.payload() == null
                || !envelope.payload().isObject()) {
            throw new InvalidEventException(
                    "Payload must be a JSON object"
            );
        }
    }

    private TransferCompletedEvent deserializePayload(
            JsonNode payload
    ) {
        try {
            return objectMapper.treeToValue(
                    payload,
                    TransferCompletedEvent.class
            );
        } catch (StreamReadException | MismatchedInputException e) {
            throw new InvalidEventException(
                    "Could not deserialize payload",
                    e
            );
        }

    }

    private void validatePayload(
            EventEnvelope envelope,
            TransferCompletedEvent event
    ) {
        if (event == null) {
            throw new InvalidEventException(
                    "Transfer event must not be null"
            );
        }

        if (!Objects.equals(
                envelope.aggregateId(),
                event.transferId()
        )) {
            throw new InvalidEventException(
                    "Aggregate ID does not match transfer ID"
            );
        }

        if (event.fromAccountId() == null
                || event.fromAccountId() <= 0) {
            throw new InvalidEventException(
                    "Invalid source account ID"
            );
        }

        if (event.toAccountId() == null
                || event.toAccountId() <= 0) {
            throw new InvalidEventException(
                    "Invalid destination account ID"
            );
        }

        if (event.fromAccountId().equals(event.toAccountId())) {
            throw new InvalidEventException(
                    "Source and destination accounts must differ"
            );
        }

        if (event.amount() == null
                || event.amount().signum() <= 0) {
            throw new InvalidEventException(
                    "Amount must be greater than zero"
            );
        }

        if (event.currency() == null) {
            throw new InvalidEventException(
                    "Currency must not be null"
            );
        }
    }
}
