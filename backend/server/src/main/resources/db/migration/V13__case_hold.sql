-- A hold keeps a case (and its whole family) from being removed by the retention clean-up,
-- for example while it is part of an audit or a legal matter.
alter table cases add column on_hold boolean not null default false;
alter table cases add column hold_reason text;
alter table cases add column hold_by text;
alter table cases add column hold_at timestamptz;
