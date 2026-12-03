alter table payments
    add column next_retry_at timestamptz,
    add column recovery_attempts integer not null default 0;

alter table payments
    add constraint chk_payment_recovery_attempts_non_negative
    check (recovery_attempts >= 0);