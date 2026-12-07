-- What an MCP server receives of the caller's token: FORWARD (the token as it came, as before),
-- EXCHANGE (a token exchanged for token_audience, RFC 8693) or NONE.
ALTER TABLE mcp ADD COLUMN caller_token varchar(32) NOT NULL DEFAULT 'FORWARD';
ALTER TABLE mcp ADD COLUMN token_audience varchar(255);
