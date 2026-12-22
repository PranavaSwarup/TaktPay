-- Shows how PostgreSQL finds the rows for our busiest queries when the tables are big.
-- Run it with "make explain". It works in a database of its own, so your data stays as it is.
\set shop '''11111111-1111-1111-1111-111111111111'''
\set shop_account '''22222222-2222-2222-2222-222222222222'''
\set someone '''33333333-3333-3333-3333-333333333333'''
\pset footer off
\pset tuples_only on

-- ---- test data: one shop that received 200,000 payments, and 300,000 payments between other people ----
set session_replication_role = replica; -- skip triggers and foreign keys while filling the tables
insert into accounts (id, type, user_id, handle, balance_paise)
select gen_random_uuid(), 'USER', gen_random_uuid(), 'user' || i, 1000000 from generate_series(1, 20000) i;
insert into accounts (id, type, user_id, handle, balance_paise, shard_count)
values (:shop_account, 'USER', :shop, 'shop', 1000000, 16);
insert into accounts (id, type, parent_id, shard_index)
select gen_random_uuid(), 'SHARD', :shop_account, i from generate_series(0, 15) i;

insert into transfers (id, sender_id, sender_handle, receiver_id, receiver_handle, amount_paise, status,
                       idempotency_key, created_at, updated_at)
select gen_random_uuid(), case when i = 77 then :someone else gen_random_uuid() end, 'a',
       case when i % 5 < 2 then :shop else gen_random_uuid() end, 'b', 1000, 'COMPLETED',
       'key' || i, now() - i * interval '1 second', now()
from generate_series(1, 500000) i;

insert into ledger_entries (transaction_id, account_id, amount_paise, created_at)
select gen_random_uuid(), case when i % 5 = 0 then s.id else gen_random_uuid() end, 1000, now()
from generate_series(1, 500000) i
join accounts s on s.parent_id = :shop_account and s.shard_index = (i / 5) % 16;

insert into outbox (topic, message_key, body, created_at, sent_at)
select 'wallet.events', 'k', '{}', now(), case when i <= 499950 then now() end from generate_series(1, 500000) i;
set session_replication_role = default;
vacuum analyze;

\echo
\echo === 1. Was this idempotency key used before?
explain (analyze, buffers, costs off, timing off)
select * from transfers where sender_id = :someone and idempotency_key = 'key77';

\echo
\echo === 2. Change a balance
explain (analyze, buffers, costs off, timing off)
update accounts set balance_paise = balance_paise - 100 where id = :shop_account and balance_paise - 100 >= 0;

\echo
\echo === 3. The next events for Kafka
explain (analyze, buffers, costs off, timing off)
select * from outbox where sent_at is null order by id limit 200;

\echo
\echo === 4. The balance of a wallet with 16 shards
explain (analyze, buffers, costs off, timing off)
select sum(balance_paise) from accounts where id = :shop_account or parent_id = :shop_account;

\echo
\echo === 5a. The latest 20 transfers of a busy shop, the way we did it first
explain (analyze, buffers, costs off, timing off)
select * from transfers where sender_id = :shop or receiver_id = :shop order by created_at desc limit 20;

\echo
\echo === 5b. The same, as two questions that an index can answer
explain (analyze, buffers, costs off, timing off)
select * from (
    (select * from transfers where sender_id = :shop order by created_at desc limit 20)
    union all
    (select * from transfers where receiver_id = :shop order by created_at desc limit 20)
) latest order by created_at desc limit 20;
