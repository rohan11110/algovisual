-- AlgoTrack accounts, login sessions and linked coding-platform accounts.

create table users (
    id            uuid primary key,
    email         varchar(254) not null unique,   -- stored lower-cased
    username      varchar(30)  not null unique,   -- lower-cased; the public profile URL
    display_name  varchar(60)  not null,
    password_hash varchar(100) not null,          -- BCrypt
    created_at    timestamp with time zone not null
);

-- Only a SHA-256 hash of each session token is stored, so a leaked table cannot be used to log in.
create table sessions (
    token_hash varchar(64) primary key,
    user_id    uuid not null references users (id) on delete cascade,
    created_at timestamp with time zone not null,
    expires_at timestamp with time zone not null
);
create index sessions_user_id on sessions (user_id);

create table platform_accounts (
    user_id    uuid        not null references users (id) on delete cascade,
    platform   varchar(20) not null,
    handle     varchar(64) not null,
    stats      text,                               -- JSON snapshot of the last successful sync
    synced_at  timestamp with time zone,           -- when stats was fetched
    sync_error varchar(300),                       -- why the last sync failed, if it did
    primary key (user_id, platform)
);
