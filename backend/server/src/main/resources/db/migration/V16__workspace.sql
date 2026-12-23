-- Workspace-wide settings an admin chooses on the screens, such as the workspace's name.
create table workspace_settings (
    key        text        primary key,
    value      text        not null,
    updated_by text,
    updated_at timestamptz not null default now()
);
