-- At $0.004 per million tokens an embedding call can cost $0.000000016, which 8 decimal places round off by up to a
-- third. 12 keep a single token's cost exact. The trigger that sums model_calls into usage_daily keeps working.
alter table model_calls alter column cost_usd type numeric(16, 12);
alter table usage_daily alter column cost_usd type numeric(18, 12);
alter table eval_answers alter column cost_usd type numeric(16, 12);
