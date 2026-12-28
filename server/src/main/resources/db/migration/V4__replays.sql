create table replay (
    id          bigint generated always as identity primary key,
    -- The version that is compared with what was live. Without it a replay only repeats the decisions.
    rule_id     text,
    version     int,
    -- Which payments are counted, by the time at which the customer paid.
    from_time   timestamptz,
    until_time  timestamptz,
    state       text        not null default 'QUEUED' check (state in ('QUEUED', 'RUNNING', 'DONE', 'FAILED')),
    created_by  text        not null,
    created_at  timestamptz not null default now(),
    started_at  timestamptz,
    -- Whoever works on it writes this every few seconds. If it is old, somebody else may take over.
    seen_at     timestamptz,
    attempt     int         not null default 0,
    finished_at timestamptz,
    payments    bigint      not null default 0,
    report      jsonb,
    error       text,
    foreign key (rule_id, version) references rule_version,
    check ((rule_id is null) = (version is null)),
    check (from_time < until_time)
);
create index replay_waiting on replay (id) where state in ('QUEUED', 'RUNNING');

grant select, insert on replay to ${app_role};
grant update (state, started_at, seen_at, attempt, finished_at, payments, report, error) on replay to ${app_role};
