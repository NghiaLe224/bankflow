
package com.bankflow.outbox.service;

import com.bankflow.outbox.entity.OutboxEventEntity;
import com.bankflow.outbox.repository.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxPublicationServiceTest {

    @Mock
    private OutboxRepository outboxRepository;

    @InjectMocks
    private OutboxPublicationService publicationService;

    private static final UUID EVENT_ID = UUID.randomUUID();

    private static final Instant PUBLISHED_AT =
            Instant.parse("2026-01-01T10:00:00Z");

    @Test
    void findPendingEvents_shouldReturnRepositoryResult() {
        OutboxEventEntity event =
                mock(OutboxEventEntity.class);

        List<OutboxEventEntity> expected =
                List.of(event);

        when(outboxRepository.findPendingEvents(100))
                .thenReturn(expected);

        List<OutboxEventEntity> actual =
                publicationService.findPendingEvents(100);

        assertSame(expected, actual);

        verify(outboxRepository).findPendingEvents(100);
    }

    @Test
    void markPublished_shouldReturnTrueWhenOneRowUpdated() {
        when(outboxRepository.markPublished(
                EVENT_ID,
                PUBLISHED_AT
        )).thenReturn(1);

        boolean result = publicationService.markPublished(
                EVENT_ID,
                PUBLISHED_AT
        );

        assertTrue(result);

        verify(outboxRepository).markPublished(
                EVENT_ID,
                PUBLISHED_AT
        );
    }

    @Test
    void markPublished_shouldReturnFalseWhenNoRowsUpdated() {
        when(outboxRepository.markPublished(
                EVENT_ID,
                PUBLISHED_AT
        )).thenReturn(0);

        boolean result = publicationService.markPublished(
                EVENT_ID,
                PUBLISHED_AT
        );

        assertFalse(result);

        verify(outboxRepository).markPublished(
                EVENT_ID,
                PUBLISHED_AT
        );
    }

    @Test
    void findPendingEvents_shouldPropagateRepositoryException() {
        RuntimeException failure =
                new IllegalStateException("Database read failed");

        when(outboxRepository.findPendingEvents(100))
                .thenThrow(failure);

        RuntimeException actual = assertThrows(
                RuntimeException.class,
                () -> publicationService.findPendingEvents(100)
        );

        assertSame(failure, actual);
    }

    @Test
    void markPublished_shouldPropagateRepositoryException() {
        RuntimeException failure =
                new IllegalStateException("Database update failed");

        when(outboxRepository.markPublished(
                EVENT_ID,
                PUBLISHED_AT
        )).thenThrow(failure);

        RuntimeException actual = assertThrows(
                RuntimeException.class,
                () -> publicationService.markPublished(
                        EVENT_ID,
                        PUBLISHED_AT
                )
        );

        assertSame(failure, actual);
    }
}
