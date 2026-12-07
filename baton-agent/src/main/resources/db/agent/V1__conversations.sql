-- Conversations kept on the server: one caller with one agent. See STATEFUL-CHAT-PLAN.md.
CREATE TABLE conversation (
    id            VARCHAR(64)   PRIMARY KEY,
    owner_id      VARCHAR(255)  NOT NULL,
    owner_name    VARCHAR(255),
    agent_id      VARCHAR(255)  NOT NULL,
    agent_name    VARCHAR(255),
    title         VARCHAR(255)  NOT NULL,
    created       TIMESTAMP     NOT NULL,
    updated       TIMESTAMP     NOT NULL,
    messages      INTEGER       NOT NULL DEFAULT 0,
    archived      BOOLEAN       NOT NULL DEFAULT FALSE,
    input_tokens  BIGINT        NOT NULL DEFAULT 0,
    output_tokens BIGINT        NOT NULL DEFAULT 0,
    total_tokens  BIGINT        NOT NULL DEFAULT 0
);
CREATE INDEX conversation_owner ON conversation (owner_id, archived, updated DESC);
CREATE INDEX conversation_updated ON conversation (updated);

CREATE TABLE conversation_message (
    conversation_id VARCHAR(64)  NOT NULL REFERENCES conversation (id) ON DELETE CASCADE,
    seq             BIGINT       NOT NULL,
    role            VARCHAR(16)  NOT NULL,
    text            TEXT         NOT NULL,
    created         TIMESTAMP    NOT NULL,
    PRIMARY KEY (conversation_id, seq)
);
