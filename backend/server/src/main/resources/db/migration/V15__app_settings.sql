-- How each workflow is looked after, apart from its design: a category to group it under, the person
-- who owns it, and whether new cases are paused. Changing these doesn't make a new design version.
create table app_settings (
    app_key    text        primary key,
    category   text,
    owner_id   text,
    paused     boolean     not null default false,
    updated_by text,
    updated_at timestamptz not null default now()
);
