create table topups (
    id              uuid primary key,
    user_id         uuid        not null,
    idempotency_key text        not null,
    amount_paise    bigint      not null check (amount_paise > 0),
    status          text        not null check (status in ('PENDING', 'SUCCEEDED', 'FAILED')),
    failure_reason  text,
    created_at      timestamptz not null,
    updated_at      timestamptz not null,
    -- The database itself guarantees that one key can only ever create one top-up.
    unique (user_id, idempotency_key)
);

create table withdrawals (
    id              uuid primary key,
    user_id         uuid        not null,
    idempotency_key text        not null,
    amount_paise    bigint      not null check (amount_paise > 0),
    status          text        not null check (status in
        ('REQUESTED', 'PAYOUT_PENDING', 'CAPTURING', 'RELEASING', 'COMPLETED', 'FAILED')),
    failure_reason  text,
    created_at      timestamptz not null,
    updated_at      timestamptz not null,
    unique (user_id, idempotency_key)
);

-- For the recovery job, which looks for payments that wait on the bank for too long.
create index topups_waiting on topups (updated_at) where status = 'PENDING';
create index withdrawals_waiting on withdrawals (updated_at) where status = 'PAYOUT_PENDING';
