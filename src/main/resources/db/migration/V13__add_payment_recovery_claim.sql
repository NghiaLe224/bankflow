
ALTER TABLE payments
    ADD COLUMN recovery_claim_token UUID,
    ADD COLUMN recovery_lease_until TIMESTAMPTZ;

ALTER TABLE payments
    ADD CONSTRAINT chk_payment_recovery_claim_pair
        CHECK (
            (recovery_claim_token IS NULL AND recovery_lease_until IS NULL)
                OR
            (recovery_claim_token IS NOT NULL AND recovery_lease_until IS NOT NULL)
            );
