create table processed_events (
    consumer_name varchar(100) not null,
    event_id uuid not null,
    created_at timestamptz not null default now(),

    constraint pk_processed_events primary key (consumer_name, event_id)
);

create table transfer_notifications(
    id bigint generated always as identity primary key,
    source_event_id uuid not null,
    transfer_id bigint not null,
    recipient_account_id bigint not null,
    message varchar(255) not null,
    processed_at timestamptz not null default now(),

    CONSTRAINT uq_transfer_notification_event
        UNIQUE (source_event_id),

    CONSTRAINT chk_notification_transfer_id
        CHECK (transfer_id > 0),

    CONSTRAINT chk_notification_recipient_id
        CHECK (recipient_account_id > 0)
);