package com.bankflow.messaging;

import com.bankflow.common.exception.InvalidEventException;
import com.bankflow.messaging.service.TransferEventProcessingService;
import com.bankflow.transfer.event.TransferCompletedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TransferEventConsumerTest {

    private static final String EVENT_ID =
            "550e8400-e29b-41d4-a716-446655440000";

    private static final String CREATED_AT =
            "2026-01-01T10:00:00Z";

    private static final String VALID_PAYLOAD = """
            {
                "transferId": 101,
                "fromAccountId": 1,
                "toAccountId": 2,
                "amount": 500000.50,
                "currency": "VND"
            }
            """;

    private ObjectMapper objectMapper;

    private TransferEventProcessingService processingService;

    private TransferEventConsumer consumer;

    @BeforeEach
    void setUp() {

        objectMapper = JsonMapper.builder().build();

        processingService = mock(
                TransferEventProcessingService.class
        );

        consumer = new TransferEventConsumer(
                objectMapper,
                processingService
        );
    }

    // ==========================================
    // Happy Path
    // ==========================================

    @Test
    void consume_shouldAcceptValidMessage() {

        when(processingService.process(any(), any()))
                .thenReturn(true);

        assertDoesNotThrow(
                () -> consumer.consume(validMessage())
        );

        verify(processingService, times(1))
                .process(
                        argThat(envelope ->
                                UUID.fromString(EVENT_ID)
                                        .equals(envelope.eventId())
                        ),
                        argThat(event ->
                                Long.valueOf(101L)
                                        .equals(event.transferId())
                        )
                );
    }

    @Test
    void consume_shouldPreserveDecimalPrecision() {

        String amount = "12345678901234567.89";

        String message = validMessage()
                .replace("500000.50", amount);

        when(processingService.process(any(), any()))
                .thenReturn(true);

        assertDoesNotThrow(
                () -> consumer.consume(message)
        );

        verify(processingService, times(1))
                .process(
                        any(EventEnvelope.class),
                        argThat(event ->
                                event.amount() != null
                                        && new BigDecimal(amount)
                                        .compareTo(event.amount()) == 0
                        )
                );
    }

    // ==========================================
    // Duplicate Event
    // ==========================================

    @Test
    void consume_shouldSkipDuplicateEventWithoutException() {

        when(processingService.process(any(), any()))
                .thenReturn(false);

        assertDoesNotThrow(
                () -> consumer.consume(validMessage())
        );

        verify(processingService, times(1))
                .process(
                        any(EventEnvelope.class),
                        any(TransferCompletedEvent.class)
                );
    }

    // ==========================================
    // Processing Failure
    // ==========================================

    @Test
    void consume_shouldPropagateProcessingFailure() {

        RuntimeException failure =
                new RuntimeException("Database unavailable");

        when(processingService.process(any(), any()))
                .thenThrow(failure);

        RuntimeException exception = assertThrows(
                RuntimeException.class,
                () -> consumer.consume(validMessage())
        );

        assertSame(failure, exception);

        verify(processingService, times(1))
                .process(
                        any(EventEnvelope.class),
                        any(TransferCompletedEvent.class)
                );
    }

    // ==========================================
    // Empty Input
    // ==========================================

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void consume_shouldRejectBlankMessage(String message) {

        InvalidEventException exception =
                assertThrows(
                        InvalidEventException.class,
                        () -> consumer.consume(message)
                );

        assertEquals(
                "Message must not be blank",
                exception.getMessage()
        );

        verifyNoInteractions(processingService);
    }

    // ==========================================
    // Deserialization Failures
    // ==========================================

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidJsonMessages")
    void consume_shouldWrapDeserializationFailure(
            String scenario,
            String message,
            String expectedError
    ) {

        InvalidEventException exception =
                assertThrows(
                        InvalidEventException.class,
                        () -> consumer.consume(message)
                );

        assertEquals(
                expectedError,
                exception.getMessage()
        );

        assertInstanceOf(
                JacksonException.class,
                exception.getCause()
        );

        verifyNoInteractions(processingService);
    }

    private static Stream<Arguments> invalidJsonMessages() {

        return Stream.of(

                Arguments.of(
                        "Malformed JSON",
                        "{invalid-json",
                        "Could not deserialize event envelope"
                ),

                Arguments.of(
                        "Trailing JSON tokens",
                        validMessage() + " {}",
                        "Could not deserialize event envelope"
                ),

                Arguments.of(
                        "Invalid UUID",
                        validMessage()
                                .replace(EVENT_ID, "not-a-uuid"),
                        "Could not deserialize event envelope"
                ),

                Arguments.of(
                        "Unsupported currency",
                        validMessage()
                                .replace("\"VND\"", "\"INVALID\""),
                        "Could not deserialize payload"
                )
        );
    }

    // ==========================================
    // Envelope & Payload Validation
    // ==========================================

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidContractMessages")
    void consume_shouldRejectInvalidContract(
            String scenario,
            String message,
            String expectedError
    ) {

        InvalidEventException exception =
                assertThrows(
                        InvalidEventException.class,
                        () -> consumer.consume(message)
                );

        assertEquals(
                expectedError,
                exception.getMessage()
        );

        verifyNoInteractions(processingService);
    }

    private static Stream<Arguments> invalidContractMessages() {

        String valid = validMessage();

        return Stream.of(

                // ==================================
                // Envelope Validation
                // ==================================

                Arguments.of(
                        "Null envelope",
                        "null",
                        "Event envelope must not be null"
                ),

                Arguments.of(
                        "Null event ID",
                        valid.replace(
                                "\"" + EVENT_ID + "\"",
                                "null"
                        ),
                        "Event ID must not be null"
                ),

                Arguments.of(
                        "Null aggregate ID",
                        valid.replace(
                                "\"aggregateId\": 101",
                                "\"aggregateId\": null"
                        ),
                        "Invalid aggregate ID"
                ),

                Arguments.of(
                        "Zero aggregate ID",
                        valid.replace(
                                "\"aggregateId\": 101",
                                "\"aggregateId\": 0"
                        ),
                        "Invalid aggregate ID"
                ),

                Arguments.of(
                        "Unsupported aggregate type",
                        valid.replace(
                                "\"TRANSFER\"",
                                "\"PAYMENT\""
                        ),
                        "Unsupported aggregate type"
                ),

                Arguments.of(
                        "Unsupported event type",
                        valid.replace(
                                "\"TransferCompleted\"",
                                "\"PaymentCompleted\""
                        ),
                        "Unsupported event type"
                ),

                Arguments.of(
                        "Unsupported schema version",
                        valid.replace(
                                "\"schemaVersion\": 1",
                                "\"schemaVersion\": 2"
                        ),
                        "Unsupported schema version"
                ),

                Arguments.of(
                        "Null createdAt",
                        valid.replace(
                                "\"" + CREATED_AT + "\"",
                                "null"
                        ),
                        "Created at must not be null"
                ),

                Arguments.of(
                        "Null payload",
                        messageWithPayload("null"),
                        "Payload must be a JSON object"
                ),

                Arguments.of(
                        "Non-object payload",
                        messageWithPayload("[]"),
                        "Payload must be a JSON object"
                ),

                // ==================================
                // Payload Validation
                // ==================================

                Arguments.of(
                        "Mismatched transfer ID",
                        valid.replace(
                                "\"transferId\": 101",
                                "\"transferId\": 102"
                        ),
                        "Aggregate ID does not match transfer ID"
                ),

                Arguments.of(
                        "Null source account ID",
                        valid.replace(
                                "\"fromAccountId\": 1",
                                "\"fromAccountId\": null"
                        ),
                        "Invalid source account ID"
                ),

                Arguments.of(
                        "Zero source account ID",
                        valid.replace(
                                "\"fromAccountId\": 1",
                                "\"fromAccountId\": 0"
                        ),
                        "Invalid source account ID"
                ),

                Arguments.of(
                        "Null destination account ID",
                        valid.replace(
                                "\"toAccountId\": 2",
                                "\"toAccountId\": null"
                        ),
                        "Invalid destination account ID"
                ),

                Arguments.of(
                        "Zero destination account ID",
                        valid.replace(
                                "\"toAccountId\": 2",
                                "\"toAccountId\": 0"
                        ),
                        "Invalid destination account ID"
                ),

                Arguments.of(
                        "Same source and destination account",
                        valid.replace(
                                "\"toAccountId\": 2",
                                "\"toAccountId\": 1"
                        ),
                        "Source and destination accounts must differ"
                ),

                Arguments.of(
                        "Null amount",
                        valid.replace(
                                "\"amount\": 500000.50",
                                "\"amount\": null"
                        ),
                        "Amount must be greater than zero"
                ),

                Arguments.of(
                        "Zero amount",
                        valid.replace(
                                "\"amount\": 500000.50",
                                "\"amount\": 0"
                        ),
                        "Amount must be greater than zero"
                ),

                Arguments.of(
                        "Negative amount",
                        valid.replace(
                                "\"amount\": 500000.50",
                                "\"amount\": -100"
                        ),
                        "Amount must be greater than zero"
                ),

                Arguments.of(
                        "Null currency",
                        valid.replace(
                                "\"currency\": \"VND\"",
                                "\"currency\": null"
                        ),
                        "Currency must not be null"
                )
        );
    }

    // ==========================================
    // Timestamp Validation
    // ==========================================

    @Test
    void consume_shouldRejectInvalidTimestamp() {

        String message = validMessage()
                .replace(CREATED_AT, "invalid-timestamp");

        InvalidEventException exception =
                assertThrows(
                        InvalidEventException.class,
                        () -> consumer.consume(message)
                );

        assertEquals(
                "Invalid createdAt timestamp",
                exception.getMessage()
        );

        assertInstanceOf(
                DateTimeParseException.class,
                exception.getCause()
        );

        verifyNoInteractions(processingService);
    }

    // ==========================================
    // Test Helpers
    // ==========================================

    private static String validMessage() {
        return messageWithPayload(VALID_PAYLOAD);
    }

    private static String messageWithPayload(String payload) {

        return """
                {
                    "eventId": "%s",
                    "aggregateId": 101,
                    "aggregateType": "TRANSFER",
                    "eventType": "TransferCompleted",
                    "schemaVersion": 1,
                    "createdAt": "%s",
                    "payload": %s
                }
                """.formatted(
                EVENT_ID,
                CREATED_AT,
                payload
        );
    }
}