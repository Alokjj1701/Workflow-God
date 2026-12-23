-- Searches and filters people save on a list screen, to come back to with one click.
create table saved_views (
    id          bigserial   primary key,
    user_id     text        not null references users (id) on delete cascade,
    screen      text        not null,
    name        text        not null,
    filters     jsonb       not null,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now()
);
create unique index saved_views_name on saved_views (user_id, screen, lower(name));
