create table fraud_decisions (
    transfer_id  uuid primary key,
    sender_id    uuid        not null,
    amount_paise bigint      not null,
    risk_score   int         not null check (risk_score between 0 and 100),
    approved     boolean     not null,
    reason       text        not null,
    decided_at   timestamptz not null
);

-- A running count and total per sender gives the average without re-reading every old transfer.
create table sender_stats (
    sender_id      uuid primary key,
    transfer_count bigint not null,
    total_paise    bigint not null
);
