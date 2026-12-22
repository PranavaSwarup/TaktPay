create table users (
    id            uuid primary key,
    handle        text        not null unique check (handle ~ '^[a-z0-9_]{3,20}$'),
    full_name     text        not null,
    password_hash text        not null,
    created_at    timestamptz not null
);

create table refresh_tokens (
    id         uuid primary key,
    user_id    uuid        not null references users (id),
    token_hash text        not null unique,
    expires_at timestamptz not null,
    revoked_at timestamptz
);
create index refresh_tokens_user on refresh_tokens (user_id);
