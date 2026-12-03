CREATE INDEX idx_payments_recovery_unknown_updated
    ON payments (updated_at, id)
    WHERE status = 'UNKNOWN';
