-- Stateful chat: the state an agent declares, and how much of a conversation its model is shown.
ALTER TABLE agent ADD COLUMN state_definition text;
ALTER TABLE agent ADD COLUMN history_messages integer;
