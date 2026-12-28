package dev.sievepoint.server.decisions;

import static java.util.Map.entry;

import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.FraudLabel;
import dev.sievepoint.schemas.RuleResult;
import dev.sievepoint.schemas.RuleStatus;
import dev.sievepoint.schemas.ShadowResult;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Compares what candidates said with what the live rules did. */
@Repository
class ShadowStore {

    /**
     * Two versions of a rule that were asked about the same payments.
     *
     * @param live the version that decided, or null if the rule was not live
     */
    record Pair(int candidate, @Nullable Integer live) {}

    /** How often the outcome would have been another one, and which of the two matched. */
    record Transition(String from, String to, long onlyLive, long onlyCandidate, long both) {}

    /** Payments, and how many of them were fraud. */
    record Count(long payments, long fraud) {}

    record Matches(Count both, Count onlyLive, Count onlyCandidate) {}

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ShadowStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    void add(List<Decision> decisions) {
        List<Map<String, Object>> rows = decisions.stream()
                .flatMap(decision -> decision.getShadows().stream()
                        .filter(shadow -> matched(shadow.getResult()) || liveMatched(decision, shadow))
                        .map(shadow -> row(decision, shadow)))
                .toList();
        if (!rows.isEmpty()) {
            jdbc.sql("""
                            insert into shadow_match
                            select * from jsonb_populate_recordset(null::shadow_match, :rows::jsonb)
                            """).param("rows", json.writeValueAsString(rows)).update();
        }
    }

    private static boolean matched(RuleResult result) {
        return result.getStatus() == RuleStatus.MATCHED;
    }

    private static boolean liveMatched(Decision decision, ShadowResult shadow) {
        return decision.getResults().stream()
                .anyMatch(result -> result.getRuleId().equals(shadow.getResult().getRuleId()) && matched(result));
    }

    private static Map<String, Object> row(Decision decision, ShadowResult shadow) {
        return Map.ofEntries(
                entry("rule_id", shadow.getResult().getRuleId()),
                entry("version", shadow.getResult().getVersion()),
                entry("transaction_id", decision.getTransaction().getId()),
                entry("revision", decision.getRevision()),
                entry("live_matched", liveMatched(decision, shadow)),
                entry("matched", matched(shadow.getResult())),
                entry("live_score", decision.getScore()),
                entry("score", shadow.getScore()),
                entry("live_outcome", decision.getOutcome().name()),
                entry("outcome", shadow.getOutcome().name()));
    }

    void label(List<FraudLabel> labels) {
        List<Map<String, String>> rows = labels.stream()
                .map(label -> Map.of("transaction_id", label.getTransactionId(), "pattern", label.getPattern()))
                .toList();
        jdbc.sql("""
                        insert into label select * from jsonb_populate_recordset(null::label, :rows::jsonb)
                        on conflict (transaction_id) do nothing
                        """).param("rows", json.writeValueAsString(rows)).update();
    }

    /**
     * The newest pair in which this version was in shadow.
     *
     * @param live only beside this version, or 0 if the rule was not live
     */
    Optional<Pair> newestPair(String rule, int version, @Nullable Integer live) {
        return jdbc.sql("""
                        select l.version from revision_rule s
                          left join revision_rule l
                                 on l.revision = s.revision and l.rule_id = s.rule_id and l.mode = 'LIVE'
                         where s.rule_id = :rule and s.version = :version and s.mode = 'SHADOW'
                           and (:live::int is null or coalesce(l.version, 0) = :live::int)
                         order by s.revision desc limit 1
                        """)
                .param("rule", rule)
                .param("version", version)
                .param("live", live)
                .query((rs, _) -> new Pair(version, rs.getObject("version", Integer.class)))
                .optional();
    }

    /** Every revision in which this pair was asked. */
    List<Long> revisions(String rule, Pair pair) {
        return jdbc.sql("""
                        select s.revision from revision_rule s
                          left join revision_rule l
                                 on l.revision = s.revision and l.rule_id = s.rule_id and l.mode = 'LIVE'
                         where s.rule_id = :rule and s.version = :candidate and s.mode = 'SHADOW'
                           and l.version is not distinct from :live::int
                        """)
                .param("rule", rule)
                .param("candidate", pair.candidate())
                .param("live", pair.live())
                .query(Long.class)
                .list();
    }

    /** All payments of some revisions. */
    Count total(List<Long> revisions) {
        return jdbc.sql("""
                        select (select count(*) from decision where revision = any(:revisions)) as payments,
                               (select count(*) from label join decision using (transaction_id)
                                 where revision = any(:revisions)) as fraud
                        """)
                .param("revisions", revisions.toArray(Long[]::new))
                .query((rs, _) -> new Count(rs.getLong("payments"), rs.getLong("fraud")))
                .single();
    }

    Matches matches(String rule, Pair pair, List<Long> revisions) {
        return jdbc.sql("""
                        select count(*) filter (where live_matched and matched) as both,
                               count(pattern) filter (where live_matched and matched) as both_fraud,
                               count(*) filter (where not matched) as live,
                               count(pattern) filter (where not matched) as live_fraud,
                               count(*) filter (where not live_matched) as candidate,
                               count(pattern) filter (where not live_matched) as candidate_fraud
                          from shadow_match left join label using (transaction_id)
                         where rule_id = :rule and version = :candidate and revision = any(:revisions)
                        """)
                .param("rule", rule)
                .param("candidate", pair.candidate())
                .param("revisions", revisions.toArray(Long[]::new))
                .query((rs, _) -> new Matches(
                        new Count(rs.getLong("both"), rs.getLong("both_fraud")),
                        new Count(rs.getLong("live"), rs.getLong("live_fraud")),
                        new Count(rs.getLong("candidate"), rs.getLong("candidate_fraud"))))
                .single();
    }

    /** Most frequent first. */
    List<Transition> transitions(String rule, Pair pair, List<Long> revisions) {
        return jdbc.sql("""
                        select live_outcome, outcome, count(*) filter (where not matched) as only_live,
                               count(*) filter (where not live_matched) as only_candidate,
                               count(*) filter (where live_matched and matched) as both
                          from shadow_match
                         where rule_id = :rule and version = :candidate and revision = any(:revisions)
                           and live_outcome <> outcome
                         group by live_outcome, outcome order by count(*) desc, live_outcome, outcome
                        """)
                .param("rule", rule)
                .param("candidate", pair.candidate())
                .param("revisions", revisions.toArray(Long[]::new))
                .query((rs, _) -> new Transition(
                        rs.getString("live_outcome"),
                        rs.getString("outcome"),
                        rs.getLong("only_live"),
                        rs.getLong("only_candidate"),
                        rs.getLong("both")))
                .list();
    }

    /** The newest payments that only one of the two matched, as many of each kind as there are asked for. */
    List<String> examples(String rule, Pair pair, List<Long> revisions, int each) {
        return jdbc.sql("""
                        select transaction_id from (
                            select transaction_id, matched, occurred_at,
                                   row_number() over (partition by matched
                                                      order by live_outcome = m.outcome, occurred_at desc) as place
                              from shadow_match m join decision using (transaction_id)
                             where rule_id = :rule and version = :candidate and m.revision = any(:revisions)
                               and live_matched <> matched
                        ) numbered where place <= :each order by matched, occurred_at desc
                        """)
                .param("rule", rule)
                .param("candidate", pair.candidate())
                .param("revisions", revisions.toArray(Long[]::new))
                .param("each", each)
                .query(String.class)
                .list();
    }

    /** What kind of fraud a payment was, if it was one. */
    Map<String, String> patterns(List<String> transactions) {
        return transactions.isEmpty()
                ? Map.of()
                : jdbc
                        .sql("select transaction_id, pattern from label where transaction_id in (:transactions)")
                        .param("transactions", transactions)
                        .query((rs, _) -> entry(rs.getString("transaction_id"), rs.getString("pattern")))
                        .stream()
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
