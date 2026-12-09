
package com.bankflow.outbox.repository;

import com.bankflow.outbox.entity.OutboxEventEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:postgresql://localhost:5432/bankflow_outbox_test",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.listener.auto-startup=false",
        "bankflow.messaging.outbox.enabled=false"
})
@Transactional
class OutboxPublicationRepositoryIntegrationTest {

    private static final Instant BASE_TIME =
            Instant.parse("2026-01-01T10:00:00Z");

    @Autowired
    private OutboxRepository outboxRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @PersistenceContext
    private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        String databaseName = jdbcTemplate.queryForObject(
                "SELECT current_database()",
                String.class
        );

        assertEquals(
                "bankflow_outbox_test",
                databaseName,
                "Must use isolated test database"
        );

        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events",
                Long.class
        );

        assertEquals(
                Long.valueOf(0),
                count,
                "Test outbox table must be empty"
        );
    }

    @Test
    void findPendingEvents_shouldReturnOnlyPendingEvents() {
        UUID pendingId = insertPending(BASE_TIME);

        insertEvent(
                UUID.randomUUID(),
                BASE_TIME.minusSeconds(10),
                BASE_TIME
        );

        List<OutboxEventEntity> events =
                outboxRepository.findPendingEvents(100);

        assertEquals(1, events.size());
        assertEquals(pendingId, events.getFirst().getId());
        assertEquals(
                "PENDING",
                events.getFirst().getStatus().name()
        );
    }

    @Test
    void findPendingEvents_shouldOrderByCreatedAtAscending() {
        UUID newest = insertPending(
                BASE_TIME.plusSeconds(20)
        );

        UUID oldest = insertPending(BASE_TIME);

        UUID middle = insertPending(
                BASE_TIME.plusSeconds(10)
        );

        assertEquals(
                List.of(oldest, middle, newest),
                findPendingIds(100)
        );
    }

    @Test
    void findPendingEvents_shouldOrderByIdWhenCreatedAtIsSame() {
        UUID first = UUID.fromString(
                "00000000-0000-0000-0000-000000000001"
        );

        UUID second = UUID.fromString(
                "00000000-0000-0000-0000-000000000002"
        );

        UUID third = UUID.fromString(
                "00000000-0000-0000-0000-000000000003"
        );

        insertEvent(third, BASE_TIME, null);
        insertEvent(first, BASE_TIME, null);
        insertEvent(second, BASE_TIME, null);

        assertEquals(
                List.of(first, second, third),
                findPendingIds(100)
        );
    }

    @Test
    void findPendingEvents_shouldRespectLimit() {
        UUID newest = insertPending(
                BASE_TIME.plusSeconds(20)
        );

        UUID oldest = insertPending(BASE_TIME);

        UUID middle = insertPending(
                BASE_TIME.plusSeconds(10)
        );

        assertEquals(
                List.of(oldest, middle),
                findPendingIds(2)
        );

        assertEquals(
                List.of(oldest, middle, newest),
                findPendingIds(100)
        );
    }

    @Test
    void findPendingEvents_shouldReturnEmptyListWhenNoPendingEvents() {
        insertEvent(
                UUID.randomUUID(),
                BASE_TIME,
                BASE_TIME.plusSeconds(10)
        );

        List<OutboxEventEntity> events =
                outboxRepository.findPendingEvents(100);

        assertTrue(events.isEmpty());
    }

    @Test
    void findPendingEvents_shouldRejectInvalidLimit() {
        OutboxRepository repository =
                new OutboxRepository(entityManager);

        assertThrows(
                IllegalArgumentException.class,
                () -> repository.findPendingEvents(0)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> repository.findPendingEvents(-1)
        );
    }

    @Test
    void markPublished_shouldUpdatePendingEvent() {
        UUID eventId = insertPending(BASE_TIME);

        UUID anotherId = insertPending(
                BASE_TIME.plusSeconds(1)
        );

        Instant publishedAt =
                BASE_TIME.plusSeconds(10);

        int updatedRows = outboxRepository.markPublished(
                eventId,
                publishedAt
        );

        assertEquals(1, updatedRows);

        StoredEvent storedEvent = readStoredEvent(eventId);

        assertEquals("PUBLISHED", storedEvent.status());
        assertEquals(publishedAt, storedEvent.publishedAt());

        StoredEvent anotherEvent =
                readStoredEvent(anotherId);

        assertEquals("PENDING", anotherEvent.status());
        assertNull(anotherEvent.publishedAt());
    }

    @Test
    void markPublished_shouldNotOverwritePublishedEvent() {
        UUID eventId = insertPending(BASE_TIME);

        Instant firstPublishedAt =
                BASE_TIME.plusSeconds(10);

        Instant secondPublishedAt =
                BASE_TIME.plusSeconds(20);

        int firstUpdate = outboxRepository.markPublished(
                eventId,
                firstPublishedAt
        );

        int secondUpdate = outboxRepository.markPublished(
                eventId,
                secondPublishedAt
        );

        assertEquals(1, firstUpdate);
        assertEquals(0, secondUpdate);

        StoredEvent storedEvent = readStoredEvent(eventId);

        assertEquals("PUBLISHED", storedEvent.status());
        assertEquals(
                firstPublishedAt,
                storedEvent.publishedAt()
        );
    }

    @Test
    void markPublished_shouldReturnZeroWhenEventDoesNotExist() {
        UUID existingId = insertPending(BASE_TIME);

        int updatedRows = outboxRepository.markPublished(
                UUID.randomUUID(),
                BASE_TIME.plusSeconds(10)
        );

        assertEquals(0, updatedRows);

        StoredEvent existingEvent =
                readStoredEvent(existingId);

        assertEquals("PENDING", existingEvent.status());
        assertNull(existingEvent.publishedAt());
    }

    @Test
    void markPublished_shouldRejectNullArguments() {
        OutboxRepository repository =
                new OutboxRepository(entityManager);

        assertThrows(
                NullPointerException.class,
                () -> repository.markPublished(
                        null,
                        BASE_TIME
                )
        );

        assertThrows(
                NullPointerException.class,
                () -> repository.markPublished(
                        UUID.randomUUID(),
                        null
                )
        );
    }

    // ==========================================
    // Test helpers
    // ==========================================

    private UUID insertPending(Instant createdAt) {
        UUID eventId = UUID.randomUUID();

        insertEvent(eventId, createdAt, null);

        return eventId;
    }

    private void insertEvent(
            UUID eventId,
            Instant createdAt,
            Instant publishedAt
    ) {
        String status = publishedAt == null
                ? "PENDING"
                : "PUBLISHED";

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
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?)
                """,
                eventId,
                101L,
                "TRANSFER",
                "TransferCompleted",
                """
                {
                    "transferId": 101,
                    "fromAccountId": 1,
                    "toAccountId": 2,
                    "amount": 500000,
                    "currency": "VND"
                }
                """,
                status,
                createdAt.atOffset(ZoneOffset.UTC),
                publishedAt == null
                        ? null
                        : publishedAt.atOffset(ZoneOffset.UTC)
        );
    }

    private List<UUID> findPendingIds(int limit) {
        return outboxRepository.findPendingEvents(limit)
                .stream()
                .map(OutboxEventEntity::getId)
                .toList();
    }

    private StoredEvent readStoredEvent(UUID eventId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT status, published_at
                FROM outbox_events
                WHERE id = ?
                """,
                (rs, rowNum) -> {
                    OffsetDateTime publishedAt = rs.getObject(
                            "published_at",
                            OffsetDateTime.class
                    );

                    return new StoredEvent(
                            rs.getString("status"),
                            publishedAt == null
                                    ? null
                                    : publishedAt.toInstant()
                    );
                },
                eventId
        );
    }

    private record StoredEvent(
            String status,
            Instant publishedAt
    ) {
    }
}
