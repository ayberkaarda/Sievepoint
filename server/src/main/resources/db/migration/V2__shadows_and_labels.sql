alter table revision drop constraint revision_action_check;
alter table revision add constraint revision_action_check
    check (action in ('BEGIN', 'ACTIVATE', 'ROLL_BACK', 'RETIRE', 'LIMITS', 'SHADOW', 'END_SHADOW'));

-- A candidate is asked about every payment and decides nothing.
alter table revision_rule add column mode text not null default 'LIVE' check (mode in ('LIVE', 'SHADOW'));
alter table revision_rule alter column mode drop default;
alter table revision_rule drop constraint revision_rule_pkey;
alter table revision_rule add primary key (revision, mode, rule_id);

alter table decision add column shadows jsonb not null default '[]';
alter table decision alter column shadows drop default;
-- A comparison counts the payments of some revisions.
create index decision_revision on decision (revision);

-- Payments that a candidate or the live version of its rule matched. The others are too many and can be counted.
create table shadow_match (
    rule_id        text    not null,
    version        int     not null,
    transaction_id text    not null references decision,
    revision       bigint  not null references revision,
    live_matched   boolean not null,
    matched        boolean not null,
    live_score     int     not null,
    score          int     not null,
    live_outcome   text    not null,
    outcome        text    not null,
    primary key (rule_id, version, transaction_id),
    foreign key (rule_id, version) references rule_version,
    check (live_matched or matched)
);

-- What turned out to be fraud. A label can come before the decision, so there is no foreign key.
create table label (
    transaction_id text primary key,
    pattern        text not null
);

grant select, insert on shadow_match, label to ${app_role};
