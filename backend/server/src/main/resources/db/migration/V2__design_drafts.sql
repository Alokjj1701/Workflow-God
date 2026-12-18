-- Each admin's unpublished design. The visual designer, the chat and Claude (through MCP) all
-- edit this one draft, so a change made in one shows up in the others.
create table design_drafts (
    user_id      text        primary key,
    base_version int         not null,
    revision     int         not null,
    files        jsonb       not null,
    updated_via  text        not null,
    updated_at   timestamptz not null default now()
);
