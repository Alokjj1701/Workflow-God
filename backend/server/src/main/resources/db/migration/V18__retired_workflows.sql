-- A retired workflow can't be started and is tucked away in lists; cases already running carry on.
alter table app_settings add column retired boolean not null default false;
