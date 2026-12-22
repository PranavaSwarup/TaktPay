-- What the bank says happened: every line of every settlement file, exactly as we received it.
create table settlement_lines (
    batch_id     text   not null,
    reference    uuid   not null, -- our own id of the top-up or withdrawal
    bank_tx_id   text   not null,
    kind         text   not null check (kind in ('CHARGE', 'PAYOUT')),
    amount_paise bigint not null,
    status       text   not null check (status in ('SETTLED', 'REVERSED')),
    primary key (batch_id, reference)
);
create index settlement_lines_by_reference on settlement_lines (reference);

-- One row per file we have finished comparing.
create table settlement_runs (
    batch_id    text primary key,
    closed_at   timestamptz not null,
    lines       int         not null,
    differences int         not null,
    finished_at timestamptz not null
);

-- Every payment on which we and the bank disagreed, and what became of it.
create table settlement_differences (
    id                uuid primary key,
    batch_id          text        not null, -- the file in which we first noticed it
    reference         uuid        not null,
    type              text        not null check (type in
        ('MISSED_WEBHOOK', 'REVERSED_BY_BANK', 'WRONG_AMOUNT', 'NOT_IN_FILE', 'NOT_IN_OUR_RECORDS')),
    status            text        not null check (status in
        ('WAITING_FOR_NEXT_FILE', 'NEEDS_REVIEW', 'FIXED_AUTOMATICALLY', 'RESOLVED_BY_HAND')),
    our_amount_paise  bigint,
    bank_amount_paise bigint,
    note              text,
    created_at        timestamptz not null,
    updated_at        timestamptz not null,
    -- Comparing the same file twice can't report the same problem twice.
    unique (reference, type)
);
create index settlement_differences_open on settlement_differences (status)
    where status in ('WAITING_FOR_NEXT_FILE', 'NEEDS_REVIEW');

-- Top-ups and withdrawals side by side, in the bank's words. A withdrawal counts as SUCCEEDED as soon as the
-- bank has paid, even if the wallet still has to finish its part.
create view bank_payments as
select id as reference, 'CHARGE' as kind, amount_paise, status, updated_at
from topups
union all
select id, 'PAYOUT', amount_paise,
       case when status in ('CAPTURING', 'COMPLETED') then 'SUCCEEDED'
            when status = 'PAYOUT_PENDING' then 'PENDING'
            else 'FAILED' end,
       updated_at
from withdrawals;
