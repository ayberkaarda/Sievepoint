-- Two customers can have payments with the same ID. Only one of them is in the table decision, and what is found out about
-- the other must not become a case about it.
alter table fraud_case add column customer_id text not null default '';
update fraud_case c set customer_id = d.customer_id from decision d where d.transaction_id = c.transaction_id;
alter table fraud_case alter column customer_id drop default;

alter table alert add column customer_id text not null default '';
update alert a set customer_id = d.customer_id from decision d where d.transaction_id = a.transaction_id;
alter table alert alter column customer_id drop default;
alter table alert drop constraint alert_pkey;
alter table alert add primary key (transaction_id, customer_id, rule_id);

-- An alert can come before the decision. If the decision is about somebody else, the case becomes theirs.
grant update (customer_id, occurred_at) on fraud_case to ${app_role};
