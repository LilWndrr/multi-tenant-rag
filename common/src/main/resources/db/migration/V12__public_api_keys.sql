-- Public keys are shown in a web page's source, so they only ask questions, and only from the listed websites
-- (docs/decisions.md, Task 43). Keys made before this stay secret ones.
alter table api_keys
    add column type text not null default 'secret' check (type in ('secret', 'public')),
    add column allowed_origins text[] not null default '{}',
    add constraint api_keys_origins_match_type check ((type = 'public') = (cardinality(allowed_origins) > 0));
