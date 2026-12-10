package com.bankflow.messaging.service;

import com.bankflow.messaging.EventEnvelope;
import com.bankflow.messaging.repository.ProcessedEventRepository;
import com.bankflow.notification.repository.TransferNotificationRepository;
import com.bankflow.transfer.event.TransferCompletedEvent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Service
public class TransferEventProcessingService {

    private static final String CONSUMER_NAME = "transfer-notification";
    private final TransferNotificationRepository transferNotificationRepository;
    private final ProcessedEventRepository processedEventRepository;

    public TransferEventProcessingService(TransferNotificationRepository transferNotificationRepository, ProcessedEventRepository processedEventRepository) {
        this.transferNotificationRepository = Objects.requireNonNull(transferNotificationRepository);
        this.processedEventRepository = Objects.requireNonNull(processedEventRepository);
    }

    @Transactional
    public boolean process(
            EventEnvelope envelope,
            TransferCompletedEvent event
    ) {
        Objects.requireNonNull(envelope, "Envelope must not be null");
        Objects.requireNonNull(event, "Event must not be null");

        boolean processed = processedEventRepository.tryInsert(envelope.eventId(), CONSUMER_NAME);

        if(!processed) {
            return false;
        }

        transferNotificationRepository.insert(
                envelope.eventId(),
                event.transferId(),
                event.toAccountId(),
                "Received " + event.amount().toPlainString()
                        + " " + event.currency()
                        + " from account " + event.fromAccountId()
        );

        return true;
    }
}
