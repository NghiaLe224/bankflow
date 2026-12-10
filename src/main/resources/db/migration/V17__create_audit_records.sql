create table audit_records
(
    id             bigint generated always as identity primary key,
    event_type     varchar(100) not null,
    aggregate_type varchar(50)  not null,
    aggregate_id   bigint       not null,

    actor_type     varchar(20)  not null,
    actor_user_id  bigint,

    metadata       jsonb        not null default '{}'::jsonb,
    created_at     timestamptz  not null default now(),

    constraint chk_audit_actor_type
        check ( actor_type in ('USER', 'SYSTEM') ),
    constraint chk_audit_actor_consistency
        check (
            (actor_type = 'USER' and actor_user_id is not null)
                or
            (actor_type = 'SYSTEM' and actor_user_id is null)
            ),
    constraint chk_audit_metadata_object
        check ( jsonb_typeof(metadata) = 'object' )
);

create index idx_audit_records_aggregate_history
    on audit_records (aggregate_type, aggregate_id, created_at desc, id desc);
