-- When an open task that stays overdue should be escalated (from the task's escalate: setting).
alter table task_runs add column escalate_at timestamptz;
create index task_runs_escalate on task_runs (escalate_at) where status = 'OPEN' and escalate_at is not null;
