-- The admin history: every entry is chained to the one before it, like case histories,
-- so a changed or removed line shows. Entries written before this change have no hash.
alter table directory_events add column prev_hash text;
alter table directory_events add column hash text;
create index directory_events_at on directory_events (at desc);
create index directory_events_action on directory_events (action);
