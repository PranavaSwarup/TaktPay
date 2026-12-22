create table notifications (
    id         bigint generated always as identity primary key,
    user_id    uuid        not null,
    title      text        not null,
    body       text        not null,
    created_at timestamptz not null
);
-- Matches the only query: one user's notifications, newest first.
create index notifications_by_user on notifications (user_id, id desc);
