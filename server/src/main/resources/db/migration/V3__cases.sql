alter table rule drop constraint rule_kind_check;
alter table rule add constraint rule_kind_check
    check (kind in ('AMOUNT', 'VELOCITY', 'TRAVEL', 'NEW_DEVICE', 'SPENDING', 'SHARED_DEVICE'));

-- Payments that a person should look at. An alert can come before the decision, so there is no foreign key.
create table fraud_case (
    transaction_id text primary key,
    occurred_at    timestamptz not null,
    opened_at      timestamptz not null default now(),
    verdict        text check (verdict in ('FRAUD', 'LEGITIMATE')),
    marked_by      text,
    marked_at      timestamptz,
    -- Counts the changes, so that nobody overwrites what they have not seen.
    version        int         not null default 0,
    check ((verdict is null) = (marked_by is null) and (verdict is null) = (marked_at is null))
);
create index fraud_case_newest on fraud_case (occurred_at desc, transaction_id desc);
create index fraud_case_open on fraud_case (occurred_at desc, transaction_id desc) where verdict is null;

-- What people did with a case. Nobody may change it.
create table case_event (
    transaction_id text        not null references fraud_case,
    version        int         not null,
    action         text        not null check (action in ('FRAUD', 'LEGITIMATE', 'UNDO')),
    created_by     text        not null,
    created_at     timestamptz not null default now(),
    primary key (transaction_id, version)
);

create table alert (
    transaction_id text   not null references fraud_case,
    rule_id        text   not null,
    version        int    not null,
    revision       bigint not null,
    facts          jsonb  not null,
    primary key (transaction_id, rule_id)
);

grant select, insert on fraud_case, case_event, alert to ${app_role};
grant update (verdict, marked_by, marked_at, version) on fraud_case to ${app_role};
