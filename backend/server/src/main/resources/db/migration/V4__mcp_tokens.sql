-- Personal tokens an admin gives Claude Desktop or Claude Code so it can work on their draft over MCP.
-- Only a SHA-256 hash of each token is kept; the token itself is shown once, when it is made.
create table mcp_tokens (
    id           bigserial   primary key,
    user_id      text        not null,
    name         text        not null,
    token_hash   bytea       not null unique,
    last4        text        not null,
    created_at   timestamptz not null default now(),
    last_used_at timestamptz
);

create index mcp_tokens_user on mcp_tokens (user_id);
