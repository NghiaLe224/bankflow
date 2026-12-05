create table outbox_events (
    id uuid primary key ,
    aggregate_id bigint not null ,
    aggregate_type varchar(50) not null ,
    event_type varchar(100) not null ,
    payload jsonb not null ,
    status varchar(20) not null default 'PENDING',
    created_at timestamptz not null ,
    published_at timestamptz,

    constraint chk_outbox_status check (status in('PENDING', 'PUBLISHED')),
    constraint chk_outbox_payload_object check ( jsonb_typeof(payload) = 'object' ),
    constraint chk_outbox_published_at check (
        (status = 'PENDING' and published_at is null)
        or
        (status = 'PUBLISHED' and published_at is not null)
        )
);

create index idx_outbox_pending_created_id
    on outbox_events (created_at, id)
        where status = 'PENDING';
