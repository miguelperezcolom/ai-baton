-- Who started which run of a flow from Baton (Run now). The engine has no field for it, so Baton
-- keeps its own record; it also passes the person to the process as the variable batonStartedBy.
CREATE TABLE flow_run (
    process_id   varchar(255) PRIMARY KEY,
    flow_id      varchar(255) NOT NULL,
    business_key varchar(255),
    started_by   varchar(255) NOT NULL,
    started_at   timestamp    NOT NULL
);
CREATE INDEX flow_run_flow ON flow_run (flow_id, started_at);
