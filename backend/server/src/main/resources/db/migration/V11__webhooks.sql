-- Webhooks: other systems are told when cases and tasks change. Deliveries are written in the same
-- transaction as the change (so none is lost or sent for a change that didn't happen) and sent by a
-- background worker with retries. The signing secret is stored encrypted with the server's key.
create table webhooks (
    id           bigserial   primary key,
    name         text        not null,
    url          text        not null,
    secret_nonce bytea       not null,
    secret_enc   bytea       not null,
    events       text[]      not null,
    app_key      text,
    active       boolean     not null default true,
    created_by   text        not null,
    created_at   timestamptz not null default now()
);

create table webhook_deliveries (
    id              uuid        primary key,
    webhook_id      bigint      not null references webhooks (id) on delete cascade,
    event           text        not null,
    payload         text        not null,
    status          text        not null default 'PENDING' check (status in ('PENDING', 'SENT', 'FAILED')),
    attempts        int         not null default 0,
    next_attempt_at timestamptz not null default now(),
    last_status     int,
    last_error      text,
    created_at      timestamptz not null default now(),
    sent_at         timestamptz
);
create index webhook_deliveries_due on webhook_deliveries (next_attempt_at) where status = 'PENDING';
create index webhook_deliveries_hook on webhook_deliveries (webhook_id, created_at desc);
