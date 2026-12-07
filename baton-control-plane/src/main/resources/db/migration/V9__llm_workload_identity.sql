-- Anthropic workload identity federation: a model paid for by the agent's own platform identity
-- instead of an API key. NULL auth is the API key, as every existing entry is.
ALTER TABLE llm ADD COLUMN auth varchar(32);
ALTER TABLE llm ADD COLUMN wif_organization_id varchar(255);
ALTER TABLE llm ADD COLUMN wif_federation_rule_id varchar(255);
ALTER TABLE llm ADD COLUMN wif_service_account_id varchar(255);
ALTER TABLE llm ADD COLUMN wif_workspace_id varchar(255);
ALTER TABLE llm ADD COLUMN wif_identity_token_file varchar(1024);
