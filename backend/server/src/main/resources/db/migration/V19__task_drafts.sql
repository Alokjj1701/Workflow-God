-- Answers someone has typed into a task but not sent yet, so a long form survives a closed tab,
-- a dropped connection or a switch to another device. One per person per task; gone once the task is sent.
create table task_drafts (
    run_id     text        not null references task_runs (id) on delete cascade,
    user_id    text        not null,
    answers    jsonb       not null,
    updated_at timestamptz not null default now(),
    primary key (run_id, user_id)
);
