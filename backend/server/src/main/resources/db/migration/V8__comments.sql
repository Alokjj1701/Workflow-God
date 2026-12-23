-- Comments on a case, optionally about one of its tasks. Kept as written: no edits or deletes,
-- so the discussion is part of the record alongside the case history.
create table case_comments (
    id          bigserial   primary key,
    case_id     uuid        not null references cases (id) on delete cascade,
    run_id      text,
    author_id   text        not null,
    body        text        not null check (length(body) between 1 and 4000),
    mentions    text[]      not null default '{}',
    created_at  timestamptz not null default now()
);
create index case_comments_case on case_comments (case_id, id);
