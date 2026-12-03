-- An API's document can be pasted or uploaded instead of fetched, and its base URL can come from
-- the document. How Baton authenticates to it is configured per API (the secret stays in
-- credential, encrypted).
ALTER TABLE api_mcp ALTER COLUMN spec_url DROP NOT NULL;
ALTER TABLE api_mcp ALTER COLUMN base_url DROP NOT NULL;
ALTER TABLE api_mcp ADD COLUMN spec_content text;
ALTER TABLE api_mcp ADD COLUMN auth_json text;
