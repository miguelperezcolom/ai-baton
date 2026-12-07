-- Flows: automations Baton keeps and EventConductor runs. The definition is the canonical JSON of an
-- EventConductor workflow definition whose id is the flow's id; the publish_* columns say how the
-- last publication to the engine went.
CREATE TABLE flow (
    id                 varchar(255) PRIMARY KEY,
    name               varchar(255) NOT NULL,
    description        text,
    definition         text         NOT NULL,
    enabled            boolean      NOT NULL DEFAULT true,
    created            timestamp,
    updated            timestamp,
    published_revision varchar(255),
    published_at       timestamp,
    publish_error      text
);
