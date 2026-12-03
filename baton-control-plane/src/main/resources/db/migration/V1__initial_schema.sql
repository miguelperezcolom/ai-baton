-- Baton control plane: the initial schema.
-- The catalogues (llm, mcp, api_mcp, rag, agent, route, budget), token usage, what GitOps manages,
-- and the published workflow agents EventConductor reads.

CREATE TABLE agent (
    enabled boolean NOT NULL,
    created timestamp(6) without time zone,
    description character varying(2048),
    mcp_ids character varying(4096),
    peer_agent_ids character varying(4096),
    rag_ids character varying(4096),
    system_prompt character varying(32768) NOT NULL,
    id character varying(255) NOT NULL,
    llm_id character varying(255) NOT NULL,
    name character varying(255) NOT NULL,
    output_schema text
);
CREATE TABLE api_mcp (
    enabled boolean NOT NULL,
    created timestamp(6) without time zone,
    base_url character varying(2048) NOT NULL,
    description character varying(2048),
    spec_url character varying(2048) NOT NULL,
    id character varying(255) NOT NULL,
    kind character varying(255) NOT NULL,
    name character varying(255) NOT NULL,
    credential text,
    tools_json text
);
CREATE TABLE budget (
    enabled boolean NOT NULL,
    created timestamp(6) without time zone,
    limit_tokens bigint NOT NULL,
    id character varying(255) NOT NULL,
    name character varying(255),
    period character varying(255),
    scope character varying(255),
    subject_id character varying(255)
);
CREATE TABLE gitops_managed (
    entry_id character varying(255),
    kind character varying(255),
    pk character varying(255) NOT NULL
);
CREATE TABLE llm (
    enabled boolean NOT NULL,
    max_tokens integer,
    temperature double precision,
    created timestamp(6) without time zone,
    credential character varying(4096),
    base_url character varying(255),
    id character varying(255) NOT NULL,
    model character varying(255) NOT NULL,
    name character varying(255) NOT NULL,
    provider character varying(255) NOT NULL
);
CREATE TABLE mcp (
    enabled boolean NOT NULL,
    created timestamp(6) without time zone,
    timeout_seconds bigint NOT NULL,
    description character varying(2048),
    id character varying(255) NOT NULL,
    name character varying(255) NOT NULL,
    transport character varying(255) NOT NULL,
    url character varying(255) NOT NULL
);
CREATE TABLE rag (
    enabled boolean NOT NULL,
    top_k integer,
    created timestamp(6) without time zone,
    description character varying(2048),
    collection_name character varying(255),
    connection_url text,
    embedding_llm_id character varying(255),
    id character varying(255) NOT NULL,
    kind character varying(255) NOT NULL,
    name character varying(255) NOT NULL
);
CREATE TABLE route (
    enabled boolean NOT NULL,
    priority integer NOT NULL,
    created timestamp(6) without time zone,
    input_guardrail_agent_ids character varying(4096),
    output_guardrail_agent_ids character varying(4096),
    channel character varying(255),
    guardrail_failure character varying(255),
    id character varying(255) NOT NULL,
    locale character varying(255),
    name character varying(255),
    role character varying(255),
    route_prefix character varying(255),
    target_agent_id character varying(255),
    tenant character varying(255)
);
CREATE TABLE token_usage (
    input_tokens integer NOT NULL,
    output_tokens integer NOT NULL,
    total_tokens integer NOT NULL,
    occurred_at timestamp(6) with time zone,
    agent_id character varying(255),
    id character varying(255) NOT NULL,
    llm_id character varying(255),
    model character varying(255),
    roles character varying(255),
    session_id character varying(255),
    tenant character varying(255),
    user_id character varying(255),
    username character varying(255)
);
CREATE TABLE workflow_agent_document (
    id character varying(80) NOT NULL,
    ciphertext text NOT NULL
);
CREATE TABLE workflow_agent_usage_receipt (
    digest character varying(64) NOT NULL,
    id character varying(64) NOT NULL
);
ALTER TABLE ONLY agent
    ADD CONSTRAINT agent_pkey PRIMARY KEY (id);
ALTER TABLE ONLY api_mcp
    ADD CONSTRAINT api_mcp_pkey PRIMARY KEY (id);
ALTER TABLE ONLY budget
    ADD CONSTRAINT budget_pkey PRIMARY KEY (id);
ALTER TABLE ONLY gitops_managed
    ADD CONSTRAINT gitops_managed_pkey PRIMARY KEY (pk);
ALTER TABLE ONLY llm
    ADD CONSTRAINT llm_pkey PRIMARY KEY (id);
ALTER TABLE ONLY mcp
    ADD CONSTRAINT mcp_pkey PRIMARY KEY (id);
ALTER TABLE ONLY rag
    ADD CONSTRAINT rag_pkey PRIMARY KEY (id);
ALTER TABLE ONLY route
    ADD CONSTRAINT route_pkey PRIMARY KEY (id);
ALTER TABLE ONLY token_usage
    ADD CONSTRAINT token_usage_pkey PRIMARY KEY (id);
ALTER TABLE ONLY workflow_agent_document
    ADD CONSTRAINT workflow_agent_document_pkey PRIMARY KEY (id);
ALTER TABLE ONLY workflow_agent_usage_receipt
    ADD CONSTRAINT workflow_agent_usage_receipt_pkey PRIMARY KEY (id);
CREATE INDEX idx_gitops_managed_kind ON gitops_managed USING btree (kind);
CREATE INDEX idx_token_usage_agent ON token_usage USING btree (agent_id);
CREATE INDEX idx_token_usage_llm ON token_usage USING btree (llm_id);
CREATE INDEX idx_token_usage_time ON token_usage USING btree (occurred_at);
