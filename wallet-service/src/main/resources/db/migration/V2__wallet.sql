create table accounts (
    id            uuid primary key,
    type          text        not null check (type in ('USER', 'SYSTEM')),
    user_id       uuid unique,
    handle        text unique,
    balance_paise bigint      not null default 0,
    created_at    timestamptz not null default now(),
    -- The last line of defence: whatever the Java code does, a user can never go below zero.
    constraint balance_not_negative check (balance_paise >= 0)
);

-- Money outside TaktPay. Its total is negative by exactly the amount of money users hold.
insert into accounts (id, type) values ('00000000-0000-0000-0000-000000000001', 'SYSTEM');
-- Money on hold: it has left the sender but hasn't arrived anywhere yet.
insert into accounts (id, type) values ('00000000-0000-0000-0000-000000000002', 'SYSTEM');

-- One movement of money. The entries below are its two halves.
create table ledger_transactions (
    id           uuid primary key,
    kind         text        not null,
    reference_id uuid        not null, -- the transfer, top-up or withdrawal that caused it
    created_at   timestamptz not null,
    -- The same step of the same transfer can never be booked twice.
    unique (reference_id, kind)
);

create table ledger_entries (
    id                  bigint generated always as identity primary key,
    transaction_id      uuid        not null references ledger_transactions (id),
    account_id          uuid        not null references accounts (id),
    amount_paise        bigint      not null check (amount_paise <> 0), -- negative: out, positive: in
    balance_after_paise bigint,                                         -- null for system accounts
    created_at          timestamptz not null
);
create index ledger_entries_by_account on ledger_entries (account_id, id desc);
create index ledger_entries_by_transaction on ledger_entries (transaction_id);

-- The double-entry rule, enforced by the database: the entries of a transaction must add up to zero.
-- "Deferred" means it is checked at commit, once both halves are in.
create function check_transaction_balances() returns trigger language plpgsql as $$
begin
    if (select sum(amount_paise) from ledger_entries where transaction_id = new.transaction_id) <> 0 then
        raise exception 'Ledger transaction % does not add up to zero', new.transaction_id;
    end if;
    return null;
end $$;

create constraint trigger ledger_entries_balance
    after insert on ledger_entries deferrable initially deferred
    for each row execute function check_transaction_balances();

-- History is never edited. A mistake is corrected by booking a new, opposite transaction.
create function refuse_change() returns trigger language plpgsql as $$
begin
    raise exception 'The ledger is append-only';
end $$;

create trigger ledger_entries_append_only
    before update or delete on ledger_entries
    for each row execute function refuse_change();

create table transfers (
    id              uuid primary key,
    sender_id       uuid        not null,
    sender_handle   text        not null,
    receiver_id     uuid        not null,
    receiver_handle text        not null,
    amount_paise    bigint      not null check (amount_paise > 0),
    note            text,
    status          text        not null check (status in ('PENDING_REVIEW', 'COMPLETED', 'REJECTED')),
    failure_reason  text,
    idempotency_key text        not null,
    created_at      timestamptz not null,
    updated_at      timestamptz not null,
    unique (sender_id, idempotency_key)
);
create index transfers_by_sender on transfers (sender_id, created_at desc);
create index transfers_by_receiver on transfers (receiver_id, created_at desc);
create index transfers_waiting on transfers (created_at) where status = 'PENDING_REVIEW';

create table withdrawal_holds (
    withdrawal_id uuid primary key,
    user_id       uuid        not null,
    amount_paise  bigint      not null check (amount_paise > 0),
    status        text        not null check (status in ('HELD', 'CAPTURED', 'RELEASED')),
    created_at    timestamptz not null
);
