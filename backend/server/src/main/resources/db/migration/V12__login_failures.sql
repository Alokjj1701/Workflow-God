-- Wrong passwords per network address, shared by every server, so the pause on guessing holds
-- however many servers run behind a load balancer. Rows older than the window are removed.
create table login_failures (
    address text        not null,
    at      timestamptz not null default now()
);
create index login_failures_address on login_failures (address, at);
