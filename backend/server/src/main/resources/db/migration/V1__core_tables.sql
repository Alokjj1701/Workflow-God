-- Every approved design is kept, so running cases always follow the version they started on.
create table app_versions (
    app_key      text        not null,
    version      int         not null,
    content_hash text        not null,
    definition   jsonb       not null,
    created_at   timestamptz not null default now(),
    primary key (app_key, version)
);

create sequence case_number_seq start with 1001;

-- One running workflow. The engine's whole view of the case is in "state".
create table cases (
    id           uuid        primary key,
    number       bigint      not null unique,
    app_key      text        not null,
    app_version  int         not null,
    title        text        not null,
    status       text        not null,
    started_by   text        not null,
    state        jsonb       not null,
    lock_version int         not null default 0,
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    foreign key (app_key, app_version) references app_versions (app_key, version)
);
create index cases_status_idx on cases (status);

-- A copy of each task run, kept in step with the case, so inboxes are a simple query.
create table task_runs (
    id             text        primary key,
    case_id        uuid        not null references cases (id),
    step_key       text        not null,
    task_key       text        not null,
    assigned_group text        not null,
    status         text        not null,
    opened_at      timestamptz not null,
    closed_at      timestamptz
);
create index task_runs_inbox_idx on task_runs (status, assigned_group);
create index task_runs_case_idx on task_runs (case_id);

-- Snapshots of answers. Only ever added, never changed.
create table submissions (
    id         bigserial   primary key,
    case_id    uuid        not null references cases (id),
    run_id     text        not null,
    step_key   text        not null,
    kind       text        not null,
    actor_id   text        not null,
    answers    jsonb       not null,
    note       text,
    created_at timestamptz not null
);
create index submissions_case_idx on submissions (case_id);

-- The audit trail. Only ever added. Each line carries a fingerprint of the line before it.
create table audit_events (
    id         bigserial   primary key,
    case_id    uuid        not null references cases (id),
    seq        int         not null,
    type       text        not null,
    actor_id   text,
    actor_name text        not null,
    summary    text        not null,
    changes    jsonb       not null default '[]',
    note       text,
    run_id     text,
    created_at timestamptz not null,
    prev_hash  text,
    hash       text        not null,
    unique (case_id, seq)
);

create table files (
    id           uuid        primary key,
    case_id      uuid        not null references cases (id),
    run_id       text        not null,
    name         text        not null,
    content_type text,
    size_bytes   bigint      not null,
    storage_path text        not null,
    uploaded_by  text        not null,
    created_at   timestamptz not null default now()
);
create index files_run_idx on files (run_id);
