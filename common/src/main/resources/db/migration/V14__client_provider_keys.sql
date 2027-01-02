-- A client's own OpenRouter key, encrypted with a master key that is not in the database (docs/decisions.md, Task 47).
-- A table of its own, so that no query for a tenant picks it up by accident.
create table public.client_provider_keys (
    tenant_id     uuid primary key references tenants(id) on delete cascade,
    encrypted_key bytea       not null,
    saved_at      timestamptz not null default now()
);

-- Who paid for a call: true is the client's own key. Such calls don't count toward the quota and the spending cap.
alter table model_calls add column own_key boolean not null default false;
alter table usage_daily add column own_key boolean not null default false;
alter table usage_daily drop constraint usage_daily_key;
alter table usage_daily add constraint usage_daily_key
    unique nulls not distinct (tenant_id, day, purpose, model, own_key);

-- as in V6, with own_key
create or replace function public.add_model_call_to_usage_daily() returns trigger
    language plpgsql as
$$
begin
    insert into usage_daily (tenant_id, day, purpose, model, own_key, requests, errors,
                             input_tokens, output_tokens, cached_tokens, cost_usd)
    values (new.tenant_id, (new.created_at at time zone 'UTC')::date, new.purpose, new.model, new.own_key, 1,
            case when new.status = 'ok' then 0 else 1 end,
            new.input_tokens, new.output_tokens, new.cached_tokens, coalesce(new.cost_usd, 0))
    on conflict on constraint usage_daily_key do update
        set requests      = usage_daily.requests + 1,
            errors        = usage_daily.errors + excluded.errors,
            input_tokens  = usage_daily.input_tokens + excluded.input_tokens,
            output_tokens = usage_daily.output_tokens + excluded.output_tokens,
            cached_tokens = usage_daily.cached_tokens + excluded.cached_tokens,
            cost_usd      = usage_daily.cost_usd + excluded.cost_usd;
    return null;
end
$$;

-- A document that wasn't processed because the client's own key was refused or has no credit left.
alter table documents drop constraint documents_error_code_check;
alter table documents add constraint documents_error_code_check check (error_code in
  ('queue_unavailable', 'file_unavailable', 'parse_failed', 'embedding_failed', 'spending_limit_reached',
   'provider_key_rejected', 'internal_error'));
