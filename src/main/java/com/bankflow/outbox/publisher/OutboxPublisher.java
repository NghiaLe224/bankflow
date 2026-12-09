package com.bankflow.outbox.publisher;

import com.bankflow.messaging.EventEnvelope;
import com.bankflow.outbox.entity.OutboxEventEntity;
import com.bankflow.outbox.service.OutboxPublicationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;


@Component
public class OutboxPublisher {

    private final OutboxPublicationService outboxPublicationService;
    private final ObjectMapper objectMapper;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final String transferTopic;
    private final long sendTimeoutMs;
    private static final int SCHEMA_VERSION = 1;
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    public OutboxPublisher(
            OutboxPublicationService outboxPublicationService,
            ObjectMapper objectMapper,
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${bankflow.messaging.outbox.send-timeout-ms}")
            long sendTimeoutMs,
            @Value("${bankflow.messaging.transfer-topic}")
            String transferTopic) {
        this.outboxPublicationService = Objects.requireNonNull(outboxPublicationService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.kafkaTemplate = Objects.requireNonNull(kafkaTemplate);
        if (transferTopic == null || transferTopic.isBlank()) {
            throw new IllegalArgumentException("Transfer topic must not be blank");
        }
        if (sendTimeoutMs <= 0) {
            throw new IllegalArgumentException("Send timeout must be greater than zero");
        }
        this.sendTimeoutMs = sendTimeoutMs;
        this.transferTopic = transferTopic;
    }


    public void publishPendingEvents(int limit) {

        if (limit <= 0) {
            throw new IllegalArgumentException(
                    "Limit must be greater than zero"
            );
        }

        if (TransactionSynchronizationManager
                .isActualTransactionActive()) {
            throw new IllegalStateException(
                    "OutboxPublisher must run outside a transaction"
            );
        }

        if (Thread.currentThread().isInterrupted()) {
            return;
        }

        List<OutboxEventEntity> events;

        try {
            events = outboxPublicationService
                    .findPendingEvents(limit);

        } catch (RuntimeException e) {

            log.error(
                    "Could not read pending outbox events: errorType={}",
                    e.getClass().getSimpleName()
            );

            return;
        }

        for (OutboxEventEntity event : events) {

            if (Thread.currentThread().isInterrupted()) {
                return;
            }

            try {

                publishOne(event);

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                log.warn(
                        "Outbox publishing interrupted: eventId={}",
                        event.getId()
                );

                return;

            } catch (TimeoutException e) {

                log.warn(
                        "Outbox publish timed out: eventId={}, timeoutMs={}",
                        event.getId(),
                        sendTimeoutMs
                );

                return;

            } catch (ExecutionException e) {

                Throwable cause = e.getCause();

                log.error(
                        "Kafka delivery failed: eventId={}, errorType={}",
                        event.getId(),
                        cause == null
                                ? e.getClass().getSimpleName()
                                : cause.getClass().getSimpleName()
                );

                return;

            } catch (RuntimeException e) {

                log.error(
                        "Outbox event processing failed: eventId={}, errorType={}",
                        event.getId(),
                        e.getClass().getSimpleName()
                );

                return;
            }
        }
    }


    private EventEnvelope createEnvelope(OutboxEventEntity event) {

        Objects.requireNonNull(event, "Event must not be null");

        if (!"TRANSFER".equals(event.getAggregateType()) || !"TransferCompleted".equals(event.getEventType())) {
            throw new IllegalArgumentException("Unsupported outbox event type");
        }

        JsonNode payload = objectMapper
                .reader()
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .readTree(event.getPayload());

        if (payload == null || !payload.isObject()) {
            throw new IllegalArgumentException(
                    "Event payload must be a JSON object"
            );
        }

        return new EventEnvelope(
                event.getId(),
                event.getAggregateId(),
                event.getAggregateType(),
                event.getEventType(),
                SCHEMA_VERSION,
                event.getCreatedAt().toString(),
                payload
        );
    }

    private void publishOne(OutboxEventEntity event)
            throws InterruptedException,
            ExecutionException,
            TimeoutException {

        EventEnvelope envelope = createEnvelope(event);

        String message =
                objectMapper.writeValueAsString(envelope);

        String key = event.getAggregateId().toString();

        CompletableFuture<SendResult<String, String>> future =
                kafkaTemplate.send(
                        transferTopic,
                        key,
                        message
                );

        SendResult<String, String> result =
                future.get(
                        sendTimeoutMs,
                        TimeUnit.MILLISECONDS
                );

        boolean markedPublished =
                outboxPublicationService.markPublished(
                        event.getId(),
                        Instant.now()
                );

        if (!markedPublished) {
            throw new IllegalStateException(
                    "Could not mark outbox event as published: "
                            + event.getId()
            );
        }

        log.info(
                "Outbox event published: eventId={}, topic={}, partition={}, offset={}",
                event.getId(),
                result.getRecordMetadata().topic(),
                result.getRecordMetadata().partition(),
                result.getRecordMetadata().offset()
        );
    }
}
