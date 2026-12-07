-- Agent state (see STATEFUL-CHAT-PLAN.md): the values of a conversation's declared fields, and of
-- the fields a user keeps across their conversations with an agent.
CREATE TABLE conversation_state (
    conversation_id VARCHAR(64) PRIMARY KEY REFERENCES conversation (id) ON DELETE CASCADE,
    state_json      TEXT        NOT NULL,
    updated         TIMESTAMP   NOT NULL
);

CREATE TABLE agent_memory (
    owner_id   VARCHAR(255) NOT NULL,
    agent_id   VARCHAR(255) NOT NULL,
    state_json TEXT         NOT NULL,
    updated    TIMESTAMP    NOT NULL,
    PRIMARY KEY (owner_id, agent_id)
);
