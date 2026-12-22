-- This service's own copy of each user's history, built from Kafka events.
create table transactions (
    id           bigint generated always as identity primary key,
    user_id      uuid        not null,
    kind         text        not null check (kind in ('TRANSFER', 'TOP_UP', 'WITHDRAWAL')),
    direction    text        not null check (direction in ('IN', 'OUT')),
    counterparty text,
    amount_paise bigint      not null check (amount_paise > 0),
    note         text,
    occurred_at  timestamptz not null
);
create index transactions_by_user on transactions (user_id, occurred_at desc);
