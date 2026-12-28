create table api_key (
    id         text primary key check (id ~ '^key_[0-9a-f]{16}$'),
    name       text        not null check (length(name) between 1 and 100),
    role       text        not null check (role in ('READER', 'ANALYST', 'ADMIN')),
    hash       bytea       not null unique check (length(hash) = 32),
    created_at timestamptz not null default now(),
    revoked_at timestamptz
);

create table rule (
    id          text primary key check (id ~ '^[a-z][a-z0-9-]{0,39}$'),
    kind        text        not null check (kind in ('AMOUNT', 'VELOCITY', 'TRAVEL', 'NEW_DEVICE', 'SPENDING')),
    description text        not null check (length(description) <= 500),
    created_at  timestamptz not null default now()
);

-- A version never changes. Nobody may update this table.
create table rule_version (
    rule_id    text        not null references rule,
    version    int         not null check (version >= 1),
    points     int         not null check (points between 1 and 100),
    parameters jsonb       not null,
    note       text        not null check (length(note) <= 500),
    created_by text        not null,
    created_at timestamptz not null default now(),
    primary key (rule_id, version)
);

-- Every change of the live rules. The row is also the message to the engines, which is sent when published_at is null.
create table revision (
    revision     bigint primary key check (revision >= 1),
    action       text        not null check (action in ('BEGIN', 'ACTIVATE', 'ROLL_BACK', 'RETIRE', 'LIMITS')),
    -- What the action was about.
    rule_id      text references rule,
    review_from  int         not null,
    decline_from int         not null,
    created_by   text        not null,
    created_at   timestamptz not null default now(),
    published_at timestamptz,
    check (0 < review_from and review_from < decline_from and decline_from <= 100),
    check ((rule_id is null) = (action in ('BEGIN', 'LIMITS')))
);
create index revision_unpublished on revision (revision) where published_at is null;

-- All rules that are live in a revision, so that each revision can be read without the ones before it.
create table revision_rule (
    revision bigint not null references revision,
    rule_id  text   not null,
    version  int    not null,
    primary key (revision, rule_id),
    foreign key (rule_id, version) references rule_version
);
create index revision_rule_version on revision_rule (rule_id, version);

create table decision (
    transaction_id text primary key,
    customer_id    text             not null,
    card_id        text             not null,
    amount_cents   bigint           not null,
    currency       text             not null,
    occurred_at    timestamptz      not null,
    city           text             not null,
    country        text             not null,
    latitude       double precision not null,
    longitude      double precision not null,
    device_id      text             not null,
    merchant_id    text             not null,
    received_at    timestamptz      not null,
    decided_at     timestamptz      not null,
    lateness       text             not null check (lateness in ('ON_TIME', 'LATE', 'TOO_LATE')),
    outcome        text             not null check (outcome in ('APPROVE', 'REVIEW', 'DECLINE')),
    score          int              not null,
    revision       bigint           not null,
    results        jsonb            not null
);
create index decision_customer on decision (customer_id, occurred_at desc, transaction_id desc);

grant select, insert on api_key, rule, rule_version, revision, revision_rule, decision to ${app_role};
grant update (revoked_at) on api_key to ${app_role};
grant update (published_at) on revision to ${app_role};
