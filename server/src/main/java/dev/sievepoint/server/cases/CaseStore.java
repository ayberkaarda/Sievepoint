package dev.sievepoint.server.cases;

import static java.util.Map.entry;

import dev.sievepoint.schemas.Alert;
import dev.sievepoint.schemas.Decision;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
class CaseStore {

    enum Verdict {
        FRAUD,
        LEGITIMATE
    }

    /** What somebody did with a case. */
    enum CaseAction {
        FRAUD,
        LEGITIMATE,
        UNDO
    }

    enum State {
        OPEN,
        MARKED,
        ALL
    }

    /** A line of the list. */
    record CaseItem(
            String transactionId,
            Instant occurredAt,
            long amountCents,
            String customerId,
            String city,
            String outcome,
            int score,
            List<String> matched,
            @Nullable Verdict verdict,
            int version) {}

    record Marking(
            @Nullable Verdict verdict,
            @Nullable String markedBy,
            @Nullable Instant markedAt,
            int version) {}

    record CaseEvent(CaseAction action, String createdBy, Instant createdAt) {}

    /** Something that was found after the decision. */
    record AlertView(String ruleId, int version, long revision, Map<String, String> facts) {}

    /** Where a page ends. */
    record Position(Instant at, String transactionId) {}

    private final JdbcClient jdbc;
    private final JsonMapper json;

    CaseStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Opens a case for each decision. An alert can have opened one before. */
    void open(List<Decision> decisions) {
        openAll(
                decisions.stream()
                        .map(Decision::getTransaction)
                        .map(payment -> row(payment.getId(), payment.getCustomerId(), payment.getOccurredAt()))
                        .toList(),
                """
                do update set customer_id = excluded.customer_id, occurred_at = excluded.occurred_at
                 where fraud_case.customer_id <> excluded.customer_id
                """);
    }

    void add(List<Alert> alerts) {
        openAll(
                alerts.stream()
                        .map(alert -> row(alert.getTransactionId(), alert.getCustomerId(), alert.getOccurredAt()))
                        .toList(),
                "do nothing");
        jdbc.sql("""
                        insert into alert
                        select a.* from jsonb_populate_recordset(null::alert, :rows::jsonb) a
                          join fraud_case using (transaction_id)
                        on conflict do nothing
                        """)
                .param(
                        "rows",
                        json.writeValueAsString(alerts.stream()
                                .map(alert -> Map.ofEntries(
                                        entry("transaction_id", alert.getTransactionId()),
                                        entry("customer_id", alert.getCustomerId()),
                                        entry("rule_id", alert.getResult().getRuleId()),
                                        entry("version", alert.getResult().getVersion()),
                                        entry("revision", alert.getRevision()),
                                        entry("facts", alert.getResult().getFacts())))
                                .toList()))
                .update();
    }

    private static Map<String, String> row(String transaction, String customer, Instant at) {
        return Map.of("transaction_id", transaction, "customer_id", customer, "occurred_at", at.toString());
    }

    /**
     * Leaves out payments whose ID belongs to the decision of another customer.
     *
     * @param otherwise what happens if there is a case already, because of an alert or because the batch comes again
     */
    private void openAll(List<Map<String, String>> rows, String otherwise) {
        jdbc.sql("""
                        insert into fraud_case (transaction_id, customer_id, occurred_at)
                        select distinct on (transaction_id) r.transaction_id, r.customer_id, r.occurred_at
                          from jsonb_populate_recordset(null::fraud_case, :rows::jsonb) r
                         where not exists (select from decision d where d.transaction_id = r.transaction_id
                                                                    and d.customer_id <> r.customer_id)
                         order by transaction_id
                        on conflict (transaction_id) %s
                        """.formatted(otherwise))
                .param("rows", json.writeValueAsString(rows))
                .update();
    }

    /** Newest first. A case whose decision has not arrived yet is left out for a moment. */
    List<CaseItem> list(State state, @Nullable Position after, int limit) {
        String which = switch (state) {
            case OPEN -> "verdict is null";
            case MARKED -> "verdict is not null";
            case ALL -> "true";
        };
        return jdbc.sql("""
                        select c.transaction_id, c.occurred_at, c.verdict, c.version, d.amount_cents, customer_id,
                               d.city, d.outcome, d.score,
                               array(select r->>'ruleId' from jsonb_array_elements(d.results) r
                                      where r->>'status' = 'MATCHED'
                                      union select rule_id from alert a where a.transaction_id = c.transaction_id
                                                                         and a.customer_id = c.customer_id
                                      order by 1) as matched
                          from fraud_case c join decision d using (transaction_id, customer_id)
                         where %s and (:at::timestamptz is null
                                       or (c.occurred_at, c.transaction_id) < (:at::timestamptz, :id))
                         order by c.occurred_at desc, c.transaction_id desc limit :limit
                        """.formatted(which))
                .param("at", after == null ? null : after.at().atOffset(ZoneOffset.UTC))
                .param("id", after == null ? null : after.transactionId())
                .param("limit", limit)
                .query((rs, _) -> new CaseItem(
                        rs.getString("transaction_id"),
                        instant(rs, "occurred_at"),
                        rs.getLong("amount_cents"),
                        rs.getString("customer_id"),
                        rs.getString("city"),
                        rs.getString("outcome"),
                        rs.getInt("score"),
                        List.of((String[]) rs.getArray("matched").getArray()),
                        verdict(rs),
                        rs.getInt("version")))
                .list();
    }

    long open() {
        return jdbc.sql("""
                        select count(*) from fraud_case join decision using (transaction_id, customer_id)
                         where verdict is null
                        """).query(Long.class).single();
    }

    Optional<Marking> find(String transaction) {
        return find("", transaction);
    }

    /** Others who want to change the case wait until the end of the transaction. */
    Optional<Marking> lock(String transaction) {
        return find("for update", transaction);
    }

    private Optional<Marking> find(String suffix, String transaction) {
        return jdbc.sql("""
                        select verdict, marked_by, marked_at, version from fraud_case where transaction_id = :id
                        """ + suffix)
                .param("id", transaction)
                .query((rs, _) -> new Marking(
                        verdict(rs),
                        rs.getString("marked_by"),
                        rs.getObject("marked_at") == null ? null : instant(rs, "marked_at"),
                        rs.getInt("version")))
                .optional();
    }

    void change(String transaction, int version, CaseAction action, String by) {
        jdbc.sql("""
                        insert into case_event (transaction_id, version, action, created_by)
                        values (:id, :version, :action, :by)
                        """)
                .param("id", transaction)
                .param("version", version)
                .param("action", action.name())
                .param("by", by)
                .update();
        boolean undone = action == CaseAction.UNDO;
        jdbc.sql("""
                        update fraud_case set verdict = :verdict, marked_by = :by, version = :version,
                                              marked_at = case when :verdict::text is null then null else now() end
                         where transaction_id = :id
                        """)
                .param("id", transaction)
                .param("version", version)
                .param("verdict", undone ? null : action.name())
                .param("by", undone ? null : by)
                .update();
    }

    /** Oldest first. */
    List<CaseEvent> events(String transaction) {
        return jdbc.sql("""
                        select action, created_by, created_at from case_event
                         where transaction_id = :id order by version
                        """)
                .param("id", transaction)
                .query((rs, _) -> new CaseEvent(
                        CaseAction.valueOf(rs.getString("action")),
                        rs.getString("created_by"),
                        instant(rs, "created_at")))
                .list();
    }

    List<AlertView> alerts(String transaction) {
        return jdbc.sql("""
                        select rule_id, a.version, revision, facts
                          from alert a join fraud_case using (transaction_id, customer_id)
                         where transaction_id = :id order by rule_id
                        """)
                .param("id", transaction)
                .query((rs, _) -> new AlertView(
                        rs.getString("rule_id"),
                        rs.getInt("version"),
                        rs.getLong("revision"),
                        json.readValue(rs.getString("facts"), new TypeReference<>() {})))
                .list();
    }

    private static @Nullable Verdict verdict(ResultSet rs) throws SQLException {
        String verdict = rs.getString("verdict");
        return verdict == null ? null : Verdict.valueOf(verdict);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }
}
