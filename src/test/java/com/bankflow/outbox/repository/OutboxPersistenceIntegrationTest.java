package com.bankflow.outbox.repository;

import com.bankflow.outbox.domain.OutboxStatus;
import com.bankflow.outbox.entity.OutboxEventEntity;
import com.bankflow.outbox.service.OutboxService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class OutboxPersistenceIntegrationTest {

    @Autowired
    private OutboxRepository outboxRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OutboxService outboxService;

    private static final String VALID_PAYLOAD = """
            {
                "transferId": 101,
                "fromAccountId": 1,
                "toAccountId": 2,
                "amount": 500000,
                "currency": "VND"
            }
            """;

    private static final Instant CREATED_AT =
            Instant.parse("2026-12-05T09:00:00Z");

    @Test
    @Transactional
    void insert_shouldPersistEventWithJsonbPayload() {

        UUID eventId = UUID.randomUUID();

        OutboxEventEntity event =
                OutboxEventEntity.createPending(
                        eventId,
                        101L,
                        "TRANSFER",
                        "TransferCompleted",
                        VALID_PAYLOAD,
                        CREATED_AT
                );

        outboxRepository.insert(event);

        entityManager.flush();
        entityManager.clear();

        OutboxEventEntity storedEvent =
                outboxRepository.findById(eventId)
                        .orElseThrow();

        assertEquals(eventId, storedEvent.getId());

        assertEquals(101L, storedEvent.getAggregateId());

        assertEquals(
                "TRANSFER",
                storedEvent.getAggregateType()
        );

        assertEquals(
                "TransferCompleted",
                storedEvent.getEventType()
        );

        assertEquals(
                OutboxStatus.PENDING,
                storedEvent.getStatus()
        );

        assertEquals(
                CREATED_AT,
                storedEvent.getCreatedAt()
        );

        assertNull(storedEvent.getPublishedAt());

        JsonNode expectedJson =
                objectMapper.readTree(VALID_PAYLOAD);

        JsonNode actualJson =
                objectMapper.readTree(
                        storedEvent.getPayload()
                );

        assertTrue(actualJson.isObject());

        assertEquals(expectedJson, actualJson);

        String jsonType = jdbcTemplate.queryForObject(
                """
                SELECT jsonb_typeof(payload)
                FROM outbox_events
                WHERE id = ?
                """,
                String.class,
                eventId
        );

        assertEquals("object", jsonType);
    }

    @Test
    @Transactional
    void insert_shouldRejectDuplicateEventId() {

        UUID eventId = UUID.randomUUID();

        insertRawEvent(
                eventId,
                VALID_PAYLOAD,
                "PENDING",
                false
        );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> insertRawEvent(
                        eventId,
                        VALID_PAYLOAD,
                        "PENDING",
                        false
                )
        );
    }

    @Test
    @Transactional
    void insert_shouldRejectPayloadThatIsJsonString() {

        UUID eventId = UUID.randomUUID();

        String doubleSerializedPayload =
                objectMapper.writeValueAsString(
                        VALID_PAYLOAD
                );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> insertRawEvent(
                        eventId,
                        doubleSerializedPayload,
                        "PENDING",
                        false
                )
        );
    }

    @Test
    @Transactional
    void insert_shouldRejectInvalidStatus() {

        UUID eventId = UUID.randomUUID();

        assertThrows(
                DataIntegrityViolationException.class,
                () -> insertRawEvent(
                        eventId,
                        VALID_PAYLOAD,
                        "INVALID",
                        false
                )
        );
    }

    @Test
    @Transactional
    void insert_shouldRejectPendingEventWithPublishedAt() {

        UUID eventId = UUID.randomUUID();

        assertThrows(
                DataIntegrityViolationException.class,
                () -> insertRawEvent(
                        eventId,
                        VALID_PAYLOAD,
                        "PENDING",
                        true
                )
        );
    }


    @Test
    @Transactional
    void insert_shouldRejectPublishedEventWithoutPublishedAt() {

        UUID eventId = UUID.randomUUID();

        assertThrows(
                DataIntegrityViolationException.class,
                () -> insertRawEvent(
                        eventId,
                        VALID_PAYLOAD,
                        "PUBLISHED",
                        false
                )
        );
    }

    @Test
    @Transactional
    void insert_shouldAcceptPublishedEventWithPublishedAt() {

        UUID eventId = UUID.randomUUID();

        insertRawEvent(
                eventId,
                VALID_PAYLOAD,
                "PUBLISHED",
                true
        );

        OutboxEventEntity event =
                outboxRepository.findById(eventId)
                        .orElseThrow();

        assertEquals(
                OutboxStatus.PUBLISHED,
                event.getStatus()
        );

        assertNotNull(event.getPublishedAt());
    }

    @Test
    void enqueue_shouldRejectCallWithoutActiveTransaction() {

        Map<String, Object> payload =
                Map.of("transferId", 101L);

        assertThrows(
                IllegalTransactionStateException.class,
                () -> outboxService.enqueue(
                        101L,
                        "TRANSFER",
                        "TransferCompleted",
                        payload
                )
        );
    }

    private void insertRawEvent(
            UUID id,
            String payload,
            String status,
            boolean hasPublishedAt
    ) {
        jdbcTemplate.update(
                """
                INSERT INTO outbox_events (
                    id,
                    aggregate_id,
                    aggregate_type,
                    event_type,
                    payload,
                    status,
                    created_at,
                    published_at
                )
                VALUES (
                    ?,
                    101,
                    'TRANSFER',
                    'TransferCompleted',
                    CAST(? AS jsonb),
                    ?,
                    CURRENT_TIMESTAMP,
                    CASE
                        WHEN ? THEN CURRENT_TIMESTAMP
                        ELSE NULL
                    END
                )
                """,
                id,
                payload,
                status,
                hasPublishedAt
        );
    }
}
