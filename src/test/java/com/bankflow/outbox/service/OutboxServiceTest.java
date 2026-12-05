package com.bankflow.outbox.service;

import com.bankflow.outbox.domain.OutboxStatus;
import com.bankflow.outbox.entity.OutboxEventEntity;
import com.bankflow.outbox.repository.OutboxRepository;
import com.bankflow.transfer.enums.Currency;
import com.bankflow.transfer.event.TransferCompletedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxServiceTest {

    @Mock
    private OutboxRepository outboxRepository;

    private ObjectMapper objectMapper;

    private OutboxService outboxService;

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder().build();

        outboxService = new OutboxService(
                outboxRepository,
                objectMapper
        );
    }

    @Test
    void enqueue_shouldCreatePendingEvent_whenPayloadIsValid() {

        TransferCompletedEvent payload = createPayload();

        outboxService.enqueue(
                101L,
                "TRANSFER",
                "TransferCompleted",
                payload
        );

        ArgumentCaptor<OutboxEventEntity> captor =
                ArgumentCaptor.forClass(OutboxEventEntity.class);

        verify(outboxRepository).insert(captor.capture());

        OutboxEventEntity event = captor.getValue();

        assertNotNull(event.getId());

        assertEquals(101L, event.getAggregateId());
        assertEquals("TRANSFER", event.getAggregateType());
        assertEquals("TransferCompleted", event.getEventType());

        assertEquals(OutboxStatus.PENDING, event.getStatus());
        assertNotNull(event.getCreatedAt());
        assertNull(event.getPublishedAt());

        JsonNode json =
                objectMapper.readTree(event.getPayload());

        assertTrue(json.isObject());

        assertEquals(
                101L,
                json.get("transferId").longValue()
        );

        assertEquals(
                1L,
                json.get("fromAccountId").longValue()
        );

        assertEquals(
                2L,
                json.get("toAccountId").longValue()
        );

        assertEquals(
                0,
                payload.amount().compareTo(
                        json.get("amount").decimalValue()
                )
        );

        assertEquals(
                "VND",
                json.get("currency").asString()
        );

        verifyNoMoreInteractions(outboxRepository);
    }

    @Test
    void enqueue_shouldGenerateDifferentIds_whenCalledTwice() {

        TransferCompletedEvent payload = createPayload();

        outboxService.enqueue(
                101L,
                "TRANSFER",
                "TransferCompleted",
                payload
        );

        outboxService.enqueue(
                101L,
                "TRANSFER",
                "TransferCompleted",
                payload
        );

        ArgumentCaptor<OutboxEventEntity> captor =
                ArgumentCaptor.forClass(OutboxEventEntity.class);

        verify(outboxRepository, times(2))
                .insert(captor.capture());

        List<OutboxEventEntity> events =
                captor.getAllValues();

        OutboxEventEntity firstEvent = events.get(0);
        OutboxEventEntity secondEvent = events.get(1);

        assertNotNull(firstEvent.getId());
        assertNotNull(secondEvent.getId());

        assertNotEquals(
                firstEvent.getId(),
                secondEvent.getId()
        );

        assertEquals(
                firstEvent.getAggregateId(),
                secondEvent.getAggregateId()
        );

        verifyNoMoreInteractions(outboxRepository);
    }

    @Test
    void enqueue_shouldRejectNullPayload() {

        NullPointerException exception =
                assertThrows(
                        NullPointerException.class,
                        () -> outboxService.enqueue(
                                101L,
                                "TRANSFER",
                                "TransferCompleted",
                                null
                        )
                );

        assertEquals(
                "event payload must not be null",
                exception.getMessage()
        );

        verifyNoInteractions(outboxRepository);
    }

    @Test
    void enqueue_shouldNotInsertEvent_whenSerializationFails() {

        TransferCompletedEvent payload = createPayload();

        ObjectMapper failingMapper =
                mock(ObjectMapper.class);

        OutboxService failingService =
                new OutboxService(
                        outboxRepository,
                        failingMapper
                );

        IllegalStateException expectedException =
                new IllegalStateException(
                        "Serialization failed"
                );

        when(failingMapper.writeValueAsString(payload))
                .thenThrow(expectedException);

        IllegalStateException actualException =
                assertThrows(
                        IllegalStateException.class,
                        () -> failingService.enqueue(
                                101L,
                                "TRANSFER",
                                "TransferCompleted",
                                payload
                        )
                );

        assertSame(
                expectedException,
                actualException
        );

        verify(failingMapper)
                .writeValueAsString(payload);

        verifyNoInteractions(outboxRepository);
    }

    @Test
    void enqueue_shouldPropagateException_whenRepositoryFails() {

        TransferCompletedEvent payload = createPayload();

        RuntimeException expectedException =
                new RuntimeException(
                        "Outbox insert failed"
                );

        doThrow(expectedException)
                .when(outboxRepository)
                .insert(any(OutboxEventEntity.class));

        RuntimeException actualException =
                assertThrows(
                        RuntimeException.class,
                        () -> outboxService.enqueue(
                                101L,
                                "TRANSFER",
                                "TransferCompleted",
                                payload
                        )
                );

        assertSame(
                expectedException,
                actualException
        );

        verify(outboxRepository)
                .insert(any(OutboxEventEntity.class));

        verifyNoMoreInteractions(outboxRepository);
    }

    private TransferCompletedEvent createPayload() {
        return new TransferCompletedEvent(
                101L,
                1L,
                2L,
                new BigDecimal("500000"),
                Currency.VND
        );
    }
}