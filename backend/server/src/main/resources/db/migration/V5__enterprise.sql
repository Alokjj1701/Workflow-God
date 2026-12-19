-- Sign-in, the user directory, sub-workflows, claiming, due dates and notifications.

-- People who can sign in. Groups decide which tasks they see; the role decides what else they can do:
-- admin (people, designs, reopening, reassigning) or worker (only their tasks).
create table users (
    id                   text        primary key,
    name                 text        not null,
    email                text,
    role                 text        not null default 'worker' check (role in ('admin', 'worker')),
    active               boolean     not null default true,
    is_test              boolean     not null default false,
    password_hash        text,
    must_change_password boolean     not null default false,
    email_notifications  boolean     not null default true,
    failed_logins        int         not null default 0,
    locked_until         timestamptz,
    last_login_at        timestamptz,
    created_at           timestamptz not null default now(),
    updated_at           timestamptz not null default now()
);
create unique index users_email_idx on users (lower(email)) where email is not null;

create table user_groups (
    user_id    text not null references users (id) on delete cascade,
    group_name text not null,
    primary key (user_id, group_name)
);
create index user_groups_group_idx on user_groups (group_name);

-- Signed-in browsers and scripts. Only a SHA-256 hash of each session token is kept.
create table sessions (
    token_hash   bytea       primary key,
    user_id      text        not null references users (id) on delete cascade,
    created_at   timestamptz not null default now(),
    expires_at   timestamptz not null,
    last_seen_at timestamptz not null default now(),
    user_agent   text
);
create index sessions_user_idx on sessions (user_id);

-- What admins did to people, for audits.
create table directory_events (
    id        bigserial   primary key,
    at        timestamptz not null default now(),
    actor_id  text,
    action    text        not null,
    target_id text,
    detail    text
);

-- Child cases started by sub-workflow steps.
alter table cases add column workflow text;
alter table cases add column parent_id uuid references cases (id);
alter table cases add column parent_step text;
alter table cases add column item int;
create index cases_parent_idx on cases (parent_id);
create index cases_app_status_idx on cases (app_key, status, updated_at desc);

-- A run is in a group's queue, or assigned to one person, and may be taken (claimed) by someone.
alter table task_runs alter column assigned_group drop not null;
alter table task_runs add column assigned_user text;
alter table task_runs add column claimed_by text;
alter table task_runs add column due_at timestamptz;
alter table task_runs add column reason text not null default 'FLOW';
alter table task_runs add column overdue_notified_at timestamptz;
create index task_runs_user_idx on task_runs (status, assigned_user);
create index task_runs_claimed_idx on task_runs (status, claimed_by);
create index task_runs_due_idx on task_runs (due_at) where status = 'OPEN' and overdue_notified_at is null;

-- Which app each admin is designing.
create table designer_selection (
    user_id text primary key,
    app_key text not null
);

-- The in-app notification inbox.
create table notifications (
    id         bigserial   primary key,
    user_id    text        not null,
    kind       text        not null,
    title      text        not null,
    body       text,
    case_id    uuid,
    run_id     text,
    created_at timestamptz not null default now(),
    read_at    timestamptz
);
create index notifications_user_idx on notifications (user_id, created_at desc);
create index notifications_unread_idx on notifications (user_id) where read_at is null;

-- Messages to send outside the app (email now; Teams or Slack can be added as more channels).
-- Written in the same transaction as the change that caused them, then sent by a background worker.
create table notification_outbox (
    id              bigserial   primary key,
    notification_id bigint      references notifications (id),
    channel         text        not null,
    recipient       text        not null,
    subject         text        not null,
    body            text        not null,
    status          text        not null default 'PENDING' check (status in ('PENDING', 'SENT', 'FAILED')),
    attempts        int         not null default 0,
    next_attempt_at timestamptz not null default now(),
    last_error      text,
    created_at      timestamptz not null default now(),
    sent_at         timestamptz
);
create index notification_outbox_pending_idx on notification_outbox (next_attempt_at) where status = 'PENDING';
