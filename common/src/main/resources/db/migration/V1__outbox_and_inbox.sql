-- Shared by every service. Each service has its own database, so each gets its own copy of these tables.
-- Service migrations start at V2.

create table outbox (
    id          bigint generated always as identity primary key,
    topic       text        not null,
    message_key text        not null,
    body        text        not null,
    traceparent text,
    created_at  timestamptz not null,
    sent_at     timestamptz
);
-- A partial index: it only holds unsent rows, so it stays tiny however big the table gets.
create index outbox_unsent on outbox (id) where sent_at is null;

create table processed_events (
    event_id     uuid primary key,
    processed_at timestamptz not null default now()
);
