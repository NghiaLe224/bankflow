
package com.bankflow.outbox.publisher;

import com.bankflow.messaging.EventEnvelope;
import com.bankflow.outbox.entity.OutboxEventEntity;
import com.bankflow.outbox.service.OutboxPublicationService;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherTest {

    private static final String TOPIC =
            "bankflow.transfer.events";

    private static final int LIMIT = 100;

    private static final long SEND_TIMEOUT_MS = 12000L;

    private static final Instant CREATED_AT =
            Instant.parse("2026-01-01T10:00:00Z");

    @Mock
    private OutboxPublicationService publicationService;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Mock
    private CompletableFuture<SendResult<String, String>> future;

    private ObjectMapper objectMapper;

    private OutboxPublisher publisher;

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder().build();

        publisher = new OutboxPublisher(
                publicationService,
                objectMapper,
                kafkaTemplate,
                SEND_TIMEOUT_MS,
                TOPIC
        );
    }

    @Test
    void publishPendingEvents_shouldDoNothingWhenBatchIsEmpty() {

        givenBatch();

        publisher.publishPendingEvents(LIMIT);

        verify(publicationService).findPendingEvents(LIMIT);

        verifyNoInteractions(kafkaTemplate);

        verify(publicationService, never())
                .markPublished(any(), any());
    }

    @Test
    void publishPendingEvents_shouldMarkPublishedOnlyAfterAck()
            throws Exception {

        OutboxEventEntity event = pendingEvent(101L);

        givenBatch(event);

        when(kafkaTemplate.send(
                eq(TOPIC),
                eq("101"),
                anyString()
        )).thenReturn(future);

        when(future.get(
                SEND_TIMEOUT_MS,
                TimeUnit.MILLISECONDS
        )).thenAnswer(invocation -> {

            verify(publicationService, never())
                    .markPublished(any(), any());

            return successfulResult("101", "{}");
        });

        when(publicationService.markPublished(
                eq(event.getId()),
                any(Instant.class)
        )).thenReturn(true);

        publisher.publishPendingEvents(LIMIT);

        InOrder order = inOrder(
                publicationService,
                kafkaTemplate,
                future
        );

        order.verify(publicationService)
                .findPendingEvents(LIMIT);

        order.verify(kafkaTemplate)
                .send(eq(TOPIC), eq("101"), anyString());

        order.verify(future)
                .get(SEND_TIMEOUT_MS, TimeUnit.MILLISECONDS);

        order.verify(publicationService)
                .markPublished(eq(event.getId()), any(Instant.class));
    }

    @Test
    void publishPendingEvents_shouldProcessEventsSequentially() {

        OutboxEventEntity first = pendingEvent(101L);
        OutboxEventEntity second = pendingEvent(102L);

        givenBatch(first, second);

        stubSuccessfulSend();

        when(publicationService.markPublished(
                any(UUID.class),
                any(Instant.class)
        )).thenReturn(true);

        publisher.publishPendingEvents(LIMIT);

        InOrder order = inOrder(
                publicationService,
                kafkaTemplate
        );

        order.verify(publicationService)
                .findPendingEvents(LIMIT);

        order.verify(kafkaTemplate)
                .send(eq(TOPIC), eq("101"), anyString());

        order.verify(publicationService)
                .markPublished(eq(first.getId()), any(Instant.class));

        order.verify(kafkaTemplate)
                .send(eq(TOPIC), eq("102"), anyString());

        order.verify(publicationService)
                .markPublished(eq(second.getId()), any(Instant.class));

        verify(kafkaTemplate, times(2))
                .send(anyString(), anyString(), anyString());
    }

    @Test
    void publishPendingEvents_shouldSendCorrectMessageContract() {

        OutboxEventEntity event = pendingEvent(101L);

        givenBatch(event);

        stubSuccessfulSend();

        when(publicationService.markPublished(
                eq(event.getId()),
                any(Instant.class)
        )).thenReturn(true);

        publisher.publishPendingEvents(LIMIT);

        ArgumentCaptor<String> messageCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(kafkaTemplate).send(
                eq(TOPIC),
                eq("101"),
                messageCaptor.capture()
        );

        String message = messageCaptor.getValue();

        EventEnvelope envelope = objectMapper.readValue(
                message,
                EventEnvelope.class
        );

        assertEquals(event.getId(), envelope.eventId());
        assertEquals(Long.valueOf(101), envelope.aggregateId());
        assertEquals("TRANSFER", envelope.aggregateType());
        assertEquals("TransferCompleted", envelope.eventType());
        assertEquals(1, envelope.schemaVersion());
        assertEquals(CREATED_AT.toString(), envelope.createdAt());

        assertTrue(envelope.payload().isObject());

        assertEquals(
                101L,
                envelope.payload().get("transferId").asLong()
        );

        assertEquals(
                "VND",
                envelope.payload().get("currency").asString()
        );

        JsonNode root = objectMapper.readTree(message);

        assertFalse(root.has("status"));
        assertFalse(root.has("publishedAt"));

        verify(publicationService)
                .markPublished(eq(event.getId()), any(Instant.class));
    }

    @Test
    void publishPendingEvents_shouldPreserveDecimalPrecision() {

        String amount = "12345678901234567.89";

        OutboxEventEntity event = pendingEvent(
                101L,
                "TRANSFER",
                "TransferCompleted",
                validPayload(101L, amount)
        );

        givenBatch(event);

        stubSuccessfulSend();

        when(publicationService.markPublished(
                eq(event.getId()),
                any(Instant.class)
        )).thenReturn(true);

        publisher.publishPendingEvents(LIMIT);

        ArgumentCaptor<String> messageCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(kafkaTemplate).send(
                eq(TOPIC),
                eq("101"),
                messageCaptor.capture()
        );

        JsonNode root = objectMapper.reader()
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .readTree(messageCaptor.getValue());

        JsonNode amountNode = root.get("payload").get("amount");

        assertTrue(amountNode.isNumber());

        BigDecimal expected = new BigDecimal(amount);

        BigDecimal actual = new BigDecimal(amountNode.toString());

        assertEquals(0, expected.compareTo(actual));
    }

    @Test
    void publishPendingEvents_shouldRejectUnsupportedEventType() {

        OutboxEventEntity invalid = pendingEvent(
                101L,
                "PAYMENT",
                "PaymentCompleted",
                "{}"
        );

        givenBatch(invalid, pendingEvent(102L));

        publisher.publishPendingEvents(LIMIT);

        verifyNoInteractions(kafkaTemplate);

        verify(publicationService, never())
                .markPublished(any(), any());
    }

    @Test
    void publishPendingEvents_shouldStopOnMalformedJson() {

        OutboxEventEntity invalid = pendingEvent(
                101L,
                "TRANSFER",
                "TransferCompleted",
                "{invalid-json"
        );

        givenBatch(invalid, pendingEvent(102L));

        publisher.publishPendingEvents(LIMIT);

        verifyNoInteractions(kafkaTemplate);

        verify(publicationService, never())
                .markPublished(any(), any());
    }

    @Test
    void publishPendingEvents_shouldRejectNonObjectPayload() {

        OutboxEventEntity invalid = pendingEvent(
                101L,
                "TRANSFER",
                "TransferCompleted",
                "[]"
        );

        givenBatch(invalid, pendingEvent(102L));

        publisher.publishPendingEvents(LIMIT);

        verifyNoInteractions(kafkaTemplate);

        verify(publicationService, never())
                .markPublished(any(), any());
    }

    @Test
    void publishPendingEvents_shouldStopWhenSendThrowsException() {

        givenBatch(pendingEvent(101L), pendingEvent(102L));

        when(kafkaTemplate.send(
                eq(TOPIC),
                eq("101"),
                anyString()
        )).thenThrow(
                new IllegalStateException("Kafka send failed")
        );

        publisher.publishPendingEvents(LIMIT);

        verifyNoPublicationAfterSendFailure();
    }

    @Test
    void publishPendingEvents_shouldStopOnExecutionException() {

        givenBatch(pendingEvent(101L), pendingEvent(102L));

        CompletableFuture<SendResult<String, String>> failed =
                CompletableFuture.failedFuture(
                        new IllegalStateException(
                                "Kafka delivery failed"
                        )
                );

        when(kafkaTemplate.send(
                eq(TOPIC),
                eq("101"),
                anyString()
        )).thenReturn(failed);

        publisher.publishPendingEvents(LIMIT);

        verifyNoPublicationAfterSendFailure();
    }

    @Test
    void publishPendingEvents_shouldStopOnTimeout()
            throws Exception {

        givenBatch(pendingEvent(101L), pendingEvent(102L));

        when(kafkaTemplate.send(
                eq(TOPIC),
                eq("101"),
                anyString()
        )).thenReturn(future);

        when(future.get(
                SEND_TIMEOUT_MS,
                TimeUnit.MILLISECONDS
        )).thenThrow(new TimeoutException());

        publisher.publishPendingEvents(LIMIT);

        verify(future)
                .get(SEND_TIMEOUT_MS, TimeUnit.MILLISECONDS);

        verifyNoPublicationAfterSendFailure();
    }

    @Test
    void publishPendingEvents_shouldRestoreInterruptFlag()
            throws Exception {

        givenBatch(pendingEvent(101L), pendingEvent(102L));

        when(kafkaTemplate.send(
                eq(TOPIC),
                eq("101"),
                anyString()
        )).thenReturn(future);

        when(future.get(
                SEND_TIMEOUT_MS,
                TimeUnit.MILLISECONDS
        )).thenThrow(new InterruptedException());

        assertFalse(Thread.currentThread().isInterrupted());

        try {
            publisher.publishPendingEvents(LIMIT);

            assertTrue(Thread.currentThread().isInterrupted());

        } finally {
            // Clear interrupt flag to avoid affecting other tests.
            Thread.interrupted();
        }

        verifyNoPublicationAfterSendFailure();
    }

    @Test
    void publishPendingEvents_shouldStopWhenDatabaseUpdateFails() {

        OutboxEventEntity first = pendingEvent(101L);

        givenBatch(first, pendingEvent(102L));

        stubSuccessfulSend();

        when(publicationService.markPublished(
                eq(first.getId()),
                any(Instant.class)
        )).thenThrow(
                new IllegalStateException("Database update failed")
        );

        publisher.publishPendingEvents(LIMIT);

        verify(kafkaTemplate, times(1))
                .send(anyString(), anyString(), anyString());

        verify(publicationService, times(1))
                .markPublished(any(), any());

        verify(publicationService)
                .markPublished(eq(first.getId()), any(Instant.class));
    }

    @Test
    void publishPendingEvents_shouldStopWhenMarkPublishedReturnsFalse() {

        OutboxEventEntity first = pendingEvent(101L);

        givenBatch(first, pendingEvent(102L));

        stubSuccessfulSend();

        when(publicationService.markPublished(
                eq(first.getId()),
                any(Instant.class)
        )).thenReturn(false);

        publisher.publishPendingEvents(LIMIT);

        verify(kafkaTemplate, times(1))
                .send(anyString(), anyString(), anyString());

        verify(publicationService, times(1))
                .markPublished(any(), any());

        verify(publicationService)
                .markPublished(eq(first.getId()), any(Instant.class));
    }

    @Test
    void publishPendingEvents_shouldStopWhenDatabaseReadFails() {

        when(publicationService.findPendingEvents(LIMIT))
                .thenThrow(
                        new IllegalStateException("Database read failed")
                );

        publisher.publishPendingEvents(LIMIT);

        verifyNoInteractions(kafkaTemplate);

        verify(publicationService, never())
                .markPublished(any(), any());
    }

    @Test
    void publishPendingEvents_shouldRejectActiveTransaction() {

        assertFalse(
                TransactionSynchronizationManager
                        .isActualTransactionActive()
        );

        TransactionSynchronizationManager
                .setActualTransactionActive(true);

        try {
            assertThrows(
                    IllegalStateException.class,
                    () -> publisher.publishPendingEvents(LIMIT)
            );

        } finally {
            TransactionSynchronizationManager
                    .setActualTransactionActive(false);
        }

        verifyNoInteractions(
                publicationService,
                kafkaTemplate
        );
    }

    @Test
    void publishPendingEvents_shouldRejectInvalidLimit() {

        assertThrows(
                IllegalArgumentException.class,
                () -> publisher.publishPendingEvents(0)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> publisher.publishPendingEvents(-1)
        );

        verifyNoInteractions(
                publicationService,
                kafkaTemplate
        );
    }

    @Test
    void publishPendingEvents_shouldNotStartWhenThreadIsInterrupted() {

        assertFalse(Thread.currentThread().isInterrupted());

        Thread.currentThread().interrupt();

        try {
            publisher.publishPendingEvents(LIMIT);

            assertTrue(Thread.currentThread().isInterrupted());

        } finally {
            Thread.interrupted();
        }

        verifyNoInteractions(
                publicationService,
                kafkaTemplate
        );
    }

    private void givenBatch(OutboxEventEntity... events) {
        when(publicationService.findPendingEvents(LIMIT))
                .thenReturn(List.of(events));
    }

    private OutboxEventEntity pendingEvent(Long aggregateId) {
        return pendingEvent(
                aggregateId,
                "TRANSFER",
                "TransferCompleted",
                validPayload(aggregateId, "500000.50")
        );
    }

    private OutboxEventEntity pendingEvent(
            Long aggregateId,
            String aggregateType,
            String eventType,
            String payload
    ) {
        return OutboxEventEntity.createPending(
                UUID.randomUUID(),
                aggregateId,
                aggregateType,
                eventType,
                payload,
                CREATED_AT
        );
    }

    private String validPayload(Long aggregateId, String amount) {
        return """
                {
                    "transferId": %d,
                    "fromAccountId": 1,
                    "toAccountId": 2,
                    "amount": %s,
                    "currency": "VND"
                }
                """.formatted(aggregateId, amount);
    }

    private void stubSuccessfulSend() {

        when(kafkaTemplate.send(
                eq(TOPIC),
                anyString(),
                anyString()
        )).thenAnswer(invocation -> {

            String key = invocation.getArgument(1);
            String message = invocation.getArgument(2);

            return CompletableFuture.completedFuture(
                    successfulResult(key, message)
            );
        });
    }

    private SendResult<String, String> successfulResult(
            String key,
            String message
    ) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(TOPIC, key, message);

        RecordMetadata metadata = new RecordMetadata(
                new TopicPartition(TOPIC, 0),
                57L,
                0,
                CREATED_AT.toEpochMilli(),
                key.length(),
                message.length()
        );

        return new SendResult<>(record, metadata);
    }

    private void verifyNoPublicationAfterSendFailure() {

        verify(kafkaTemplate, times(1))
                .send(anyString(), anyString(), anyString());

        verify(publicationService, never())
                .markPublished(any(), any());
    }
}
