package com.bankflow.notification.repository;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

import java.util.Objects;
import java.util.UUID;

@Repository
public class TransferNotificationRepository {
    private final EntityManager entityManager;

    public TransferNotificationRepository(
            EntityManager entityManager
    ) {
        this.entityManager = Objects.requireNonNull(entityManager);
    }

    public void insert(
            UUID eventId,
            Long transferId,
            Long recipientAccountId,
            String message
    ) {

        Objects.requireNonNull(eventId, "Event ID must not be null");

        if (transferId == null || transferId <= 0) {
            throw new IllegalArgumentException(
                    "Invalid transfer ID"
            );
        }

        if (recipientAccountId == null || recipientAccountId <= 0) {
            throw new IllegalArgumentException(
                    "Invalid recipient account ID"
            );
        }

        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException(
                    "Message must not be blank"
            );
        }

        if (message.length() > 255) {
            throw new IllegalArgumentException(
                    "Message must not exceed 255 characters"
            );
        }

        int inserted = entityManager.createNativeQuery(
                        """
                                insert into transfer_notifications
                                (source_event_id, transfer_id, recipient_account_id, message)
                                values (:eventId, :transferId, :recipientAccountId, :message)
                                """
                )
                .setParameter("eventId", eventId)
                .setParameter("transferId", transferId)
                .setParameter("recipientAccountId", recipientAccountId)
                .setParameter("message", message)
                .executeUpdate();

        if (inserted != 1) {
            throw new IllegalStateException(
                    "Could not insert transfer notification"
            );
        }
    }

}
