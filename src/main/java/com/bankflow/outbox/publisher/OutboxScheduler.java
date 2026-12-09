package com.bankflow.outbox.publisher;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
@ConditionalOnProperty(
        prefix = "bankflow.messaging.outbox",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = false
)
public class OutboxScheduler {

    private final OutboxPublisher outboxPublisher;
    private final int batchSize;

    public OutboxScheduler(
            OutboxPublisher outboxPublisher,
            @Value("${bankflow.messaging.outbox.batch-size}")
            int batchSize
    ) {
        this.outboxPublisher = Objects.requireNonNull(outboxPublisher);

        if (batchSize <= 0) {
            throw new IllegalArgumentException("Batch size must be greater than zero");
        }

        this.batchSize = batchSize;
    }

    @Scheduled(
            fixedDelayString = "${bankflow.messaging.outbox.fixed-delay-ms}"
    )
    public void publishPendingEvents() {
        outboxPublisher.publishPendingEvents(batchSize);
    }
}
