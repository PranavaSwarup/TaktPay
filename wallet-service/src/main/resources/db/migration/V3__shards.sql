-- A busy wallet can be split into shards: extra accounts that receive money for it. A shard is a normal account
-- with a normal balance and normal ledger entries, so the ledger and the audit need no special cases.
alter table accounts drop constraint accounts_type_check;
alter table accounts add constraint accounts_type_check check (type in ('USER', 'SYSTEM', 'SHARD'));

alter table accounts
    add column shard_count int not null default 0, -- on the wallet: how many shards it has. 0 means not split
    add column parent_id   uuid references accounts (id), -- on a shard: the wallet it belongs to
    add column shard_index int,                           -- on a shard: 0 to shard_count - 1
    add constraint shards_have_a_parent
        check ((type = 'SHARD') = (parent_id is not null and shard_index is not null));

create unique index accounts_shards on accounts (parent_id, shard_index) where parent_id is not null;
