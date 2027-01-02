-- One client's own daily limit of answer tokens; null is the default, rag.limits.tenant-tokens-per-day
-- (docs/decisions.md, Task 46). 0 stops the client's chat.
alter table tenants add column daily_token_quota bigint check (daily_token_quota >= 0);

-- A document that wasn't processed because the platform had spent its money for the day.
alter table documents drop constraint documents_error_code_check;
alter table documents add constraint documents_error_code_check check (error_code in
  ('queue_unavailable', 'file_unavailable', 'parse_failed', 'embedding_failed', 'spending_limit_reached', 'internal_error'));
