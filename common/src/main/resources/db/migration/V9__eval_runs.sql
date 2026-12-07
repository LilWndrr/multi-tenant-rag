-- Answer evaluation runs (docs/decisions.md, Task 31): what was run (git commit, the full pipeline configuration),
-- its scores, and every answer with its grade, so two runs can be compared case by case. The questions are the eval
-- sets' own, not users' (users' questions are never stored, Task 26). No row-level security: the tenants are demo
-- tenants, and only the evaluation reads and writes these tables.
create table eval_runs (
    id         uuid        primary key default gen_random_uuid(),
    created_at timestamptz not null default now(),
    eval_set   text        not null,   -- the tenant's name
    git_commit text        not null,
    git_dirty  boolean     not null,   -- run with uncommitted changes, so the commit alone doesn't describe it
    repeats    int         not null,
    config     jsonb       not null,
    summary    jsonb       not null
);
create index on eval_runs (eval_set, created_at);

create table eval_answers (
    run_id             uuid          not null references eval_runs (id) on delete cascade,
    case_id            text          not null,
    repeat             int           not null,
    type               text          not null,
    outcome            text          not null,   -- graded, refused, ungraded (the judge failed) or failed (no answer)
    answer             text,
    correctness        text,                     -- correct, partial or incorrect
    unsupported_claims jsonb,
    judge_reason       text,
    cites_expected     boolean,                  -- at least one citation is an expected passage
    cites_all_expected boolean,
    first_token_ms     int,
    latency_ms         int,
    cost_usd           numeric(12,8),            -- the pipeline's calls for this answer, not the judge's
    primary key (run_id, case_id, repeat)
);
