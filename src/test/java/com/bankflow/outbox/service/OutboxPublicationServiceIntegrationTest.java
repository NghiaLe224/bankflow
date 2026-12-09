
package com.bankflow.outbox.service;

import com.bankflow.outbox.repository.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:postgresql://localhost:5432/bankflow_outbox_test",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.listener.auto-startup=false",
        "bankflow.messaging.outbox.enabled=false"
})
class OutboxPublicationServiceIntegrationTest {

    @Autowired
    private OutboxPublicationService publicationService;

    @MockitoBean
    private OutboxRepository outboxRepository;

    @Test
    void publicationService_shouldUseSeparateTransactions() {
        UUID eventId = UUID.randomUUID();

        Instant publishedAt =
                Instant.parse("2026-01-01T10:00:00Z");

        when(outboxRepository.findPendingEvents(100))
                .thenAnswer(invocation -> {

                    assertTrue(
                            TransactionSynchronizationManager
                                    .isActualTransactionActive()
                    );

                    assertTrue(
                            TransactionSynchronizationManager
                                    .isCurrentTransactionReadOnly()
                    );

                    return List.of();
                });

        when(outboxRepository.markPublished(
                eventId,
                publishedAt
        )).thenAnswer(invocation -> {

            assertTrue(
                    TransactionSynchronizationManager
                            .isActualTransactionActive()
            );

            assertFalse(
                    TransactionSynchronizationManager
                            .isCurrentTransactionReadOnly()
            );

            return 1;
        });

        assertFalse(
                TransactionSynchronizationManager
                        .isActualTransactionActive()
        );

        assertTrue(
                publicationService.findPendingEvents(100)
                        .isEmpty()
        );

        assertFalse(
                TransactionSynchronizationManager
                        .isActualTransactionActive()
        );

        assertTrue(
                publicationService.markPublished(
                        eventId,
                        publishedAt
                )
        );

        assertFalse(
                TransactionSynchronizationManager
                        .isActualTransactionActive()
        );

        verify(outboxRepository).findPendingEvents(100);

        verify(outboxRepository).markPublished(
                eventId,
                publishedAt
        );
    }
}
