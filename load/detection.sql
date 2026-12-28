\pset footer off
\echo Fraud by pattern. An attack is everything that happened to one customer on one day, or with one device of a farm.
with fraud as (
    select l.pattern, d.outcome <> 'APPROVE' as stopped, c.transaction_id is not null as looked_at, d.occurred_at,
           -- A farm can go on after midnight. No device belongs to two of them.
           case when l.pattern = 'DEVICE_FARM' then d.device_id
                else d.customer_id || date_trunc('day', d.occurred_at at time zone 'UTC') end as attack
      from label l join decision d using (transaction_id) left join fraud_case c using (transaction_id)
), attacks as (
    select pattern, attack, bool_or(stopped) as stopped, bool_or(looked_at) as looked_at
      from fraud group by pattern, attack
)
select f.pattern, count(*) as payments, count(*) filter (where stopped) as stopped,
       round(100.0 * count(*) filter (where stopped) / count(*), 1) as "stopped %",
       count(*) filter (where looked_at) as cases, round(100.0 * count(*) filter (where looked_at) / count(*), 1) as "cases %",
       (select count(*) from attacks a where a.pattern = f.pattern) as attacks,
       (select count(*) from attacks a where a.pattern = f.pattern and a.looked_at) as "attacks with a case"
  from fraud f group by f.pattern order by f.pattern;

\echo How much of what was found is fraud.
select what, count(*) as payments, count(pattern) as fraud, round(100.0 * count(pattern) / count(*), 1) as "precision %"
  from (select 'stopped' as what, transaction_id from decision where outcome <> 'APPROVE'
        union all select 'case', transaction_id from fraud_case
        union all select 'rule ' || (r->>'ruleId'), transaction_id
                    from decision, jsonb_array_elements(results) r where r->>'status' = 'MATCHED'
        union all select 'rule ' || rule_id, transaction_id from alert) found
  left join label using (transaction_id) group by what order by what;

\echo Honest payments that were stopped, per thousand.
select round(1000.0 * count(*) filter (where outcome <> 'APPROVE') / count(*), 2) as "per thousand"
  from decision left join label using (transaction_id) where pattern is null;
