-- An agent can run on a Claude Code account instead of a model: then it has no LLM.
ALTER TABLE agent ALTER COLUMN llm_id DROP NOT NULL;
ALTER TABLE agent ADD COLUMN claude_code_account_id varchar(255);
