-- Claude Code accounts: a person's Claude subscription, run as Claude Code by baton-claude-code.
-- token and github_token hold ciphertext only; settings_json is the non-secret configuration.
CREATE TABLE claude_code_account (
    id character varying(255) NOT NULL PRIMARY KEY,
    name character varying(255) NOT NULL,
    owner character varying(255) NOT NULL,
    description character varying(2048),
    settings_json text,
    token text,
    github_token text,
    enabled boolean NOT NULL,
    created timestamp(6) without time zone
);
