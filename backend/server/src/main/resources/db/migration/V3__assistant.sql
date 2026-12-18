-- Each admin's own Claude API key, encrypted with the server's secret key. Never sent back to a browser.
create table admin_api_keys (
    user_id    text        primary key,
    ciphertext bytea       not null,
    nonce      bytea       not null,
    last4      text        not null,
    created_at timestamptz not null default now()
);

-- One conversation per admin with the in-app assistant: the messages as sent to the API,
-- and a simpler transcript for the chat panel.
create table assistant_chats (
    user_id    text        primary key,
    messages   jsonb       not null,
    transcript jsonb       not null,
    model      text        not null,
    updated_at timestamptz not null default now()
);
