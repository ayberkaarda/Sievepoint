-- Two different payments with the same ID. The first one is in the table decision.
create table reused_id (
    transaction_id text        not null,
    customer_id    text        not null,
    occurred_at    timestamptz not null,
    decision       jsonb       not null,
    seen_at        timestamptz not null default now(),
    primary key (transaction_id, customer_id, occurred_at)
);
grant select, insert on reused_id to ${app_role};

-- A revision is complete when its transaction ends. Decisions name it, so nothing may be added to it later.
alter table revision add column written_in xid8 not null default pg_current_xact_id();

create function only_with_its_revision() returns trigger language plpgsql as $$
begin
    if not exists (select from revision where revision = new.revision and written_in = pg_current_xact_id()) then
        raise exception 'revision % is complete', new.revision using errcode = 'insufficient_privilege';
    end if;
    return new;
end $$;

create trigger only_with_its_revision before insert on revision_rule
    for each row execute function only_with_its_revision();
