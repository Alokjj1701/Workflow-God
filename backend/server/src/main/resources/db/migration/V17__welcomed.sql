-- When each person closed the first-time welcome, so it shows once.
alter table users add column welcomed_at timestamptz;
