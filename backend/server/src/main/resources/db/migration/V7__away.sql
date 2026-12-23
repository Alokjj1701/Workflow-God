-- Out of office: while someone is away, tasks for them go to the person they chose.
create table away_periods (
    id          bigserial   primary key,
    user_id     text        not null references users (id) on delete cascade,
    delegate_id text        not null references users (id) on delete cascade,
    starts_on   date        not null,
    ends_on     date        not null,
    note        text,
    created_by  text,
    created_at  timestamptz not null default now(),
    applied_at  timestamptz,
    cancelled_at timestamptz,
    check (ends_on >= starts_on),
    check (user_id <> delegate_id)
);
create index away_periods_user on away_periods (user_id) where cancelled_at is null;
