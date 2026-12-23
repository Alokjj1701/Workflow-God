-- Access tokens for other systems (an ERP, a script, a reporting tool). Each acts as one person,
-- can only do what its scopes allow, and stops working on its end date or when revoked.
-- Only a SHA-256 hash of the token is kept; the token itself is shown once, when it is made.
create table api_tokens (
    id           bigserial   primary key,
    user_id      text        not null references users (id) on delete cascade,
    name         text        not null,
    token_hash   bytea       not null unique,
    last4        text        not null,
    scopes       text[]      not null,
    created_by   text        not null,
    created_at   timestamptz not null default now(),
    expires_at   timestamptz not null,
    last_used_at timestamptz,
    revoked_at   timestamptz
);
create index api_tokens_user on api_tokens (user_id);
