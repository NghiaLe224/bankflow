ALTER TABLE processed_events
    RENAME COLUMN created_at TO processed_at;

ALTER TABLE transfer_notifications
    RENAME COLUMN processed_at TO created_at;
