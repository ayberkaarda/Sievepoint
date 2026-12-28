package dev.sievepoint.server.decisions;

import static java.util.Map.entry;

import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.RuleResult;
import dev.sievepoint.schemas.Transaction;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
class DecisionStore {

    /** What a rule said about the payment. */
    record ResultView(String ruleId, int version, int points, String status, Map<String, String> facts) {}

    /** What a candidate would have done in place of the live version of its rule. */
    record ShadowView(ResultView result, int score, String outcome) {}

    record DecisionView(
            String transactionId,
            String customerId,
            String cardId,
            long amountCents,
            String currency,
            Instant occurredAt,
            String city,
            String country,
            String deviceId,
            String merchantId,
            Instant receivedAt,
            Instant decidedAt,
            String lateness,
            String outcome,
            int score,
            long revision,
            List<ResultView> results,
            List<ShadowView> shadows) {}

    /** Where a page ends. */
    record Position(Instant at, String transactionId) {}

    private static final Logger log = LoggerFactory.getLogger(DecisionStore.class);

    private final JdbcClient jdbc;
    private final JsonMapper json;

    DecisionStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /**
     * Stores what is not there yet. Kafka may deliver a batch again, and the first decision about a payment stays.
     *
     * @return the ones that are new
     */
    List<Decision> add(List<Decision> decisions) {
        Set<String> added = new HashSet<>(jdbc.sql("""
                        insert into decision
                        select * from jsonb_populate_recordset(null::decision, :rows::jsonb)
                        on conflict (transaction_id) do nothing returning transaction_id
                        """)
                .param(
                        "rows",
                        json.writeValueAsString(
                                decisions.stream().map(DecisionStore::row).toList()))
                .query(String.class)
                .list());
        if (added.size() < decisions.size()) {
            keepOthers(decisions);
        }
        return decisions.stream()
                // If the batch itself has a payment twice, only the first one was stored.
                .filter(decision -> added.remove(decision.getTransaction().getId()))
                .toList();
    }

    /**
     * Two different payments with one ID are a mistake of the sender. Each engine only sees its own customers and
     * decides about both. Here is only place for one, so the other is kept next to it.
     */
    private void keepOthers(List<Decision> decisions) {
        int others = jdbc.sql("""
                        insert into reused_id (transaction_id, customer_id, occurred_at, decision)
                        select r.transaction_id, r.customer_id, r.occurred_at, to_jsonb(r)
                          from jsonb_populate_recordset(null::decision, :rows::jsonb) r
                          join decision d using (transaction_id)
                         where (d.customer_id, d.occurred_at) is distinct from (r.customer_id, r.occurred_at)
                        on conflict do nothing
                        """)
                .param(
                        "rows",
                        json.writeValueAsString(
                                decisions.stream().map(DecisionStore::row).toList()))
                .update();
        if (others > 0) {
            log.warn("{} payments have the ID of another one, see the table reused_id", others);
        }
    }

    /** The names are the columns. */
    private static Map<String, Object> row(Decision decision) {
        Transaction payment = decision.getTransaction();
        return Map.ofEntries(
                entry("transaction_id", payment.getId()),
                entry("customer_id", payment.getCustomerId()),
                entry("card_id", payment.getCardId()),
                entry("amount_cents", payment.getAmountCents()),
                entry("currency", payment.getCurrency()),
                entry("occurred_at", payment.getOccurredAt().toString()),
                entry("city", payment.getCity()),
                entry("country", payment.getCountry()),
                entry("latitude", payment.getLatitude()),
                entry("longitude", payment.getLongitude()),
                entry("device_id", payment.getDeviceId()),
                entry("merchant_id", payment.getMerchantId()),
                entry("received_at", decision.getReceivedAt().toString()),
                entry("decided_at", decision.getDecidedAt().toString()),
                entry("lateness", decision.getLateness().name()),
                entry("outcome", decision.getOutcome().name()),
                entry("score", decision.getScore()),
                entry("revision", decision.getRevision()),
                entry(
                        "results",
                        decision.getResults().stream().map(DecisionStore::view).toList()),
                entry(
                        "shadows",
                        decision.getShadows().stream()
                                .map(shadow -> new ShadowView(
                                        view(shadow.getResult()),
                                        shadow.getScore(),
                                        shadow.getOutcome().name()))
                                .toList()));
    }

    private static ResultView view(RuleResult result) {
        return new ResultView(
                result.getRuleId(),
                result.getVersion(),
                result.getPoints(),
                result.getStatus().name(),
                result.getFacts());
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    Optional<DecisionView> find(String transaction) {
        return jdbc.sql("select * from decision where transaction_id = :id")
                .param("id", transaction)
                .query((rs, _) -> view(rs))
                .optional();
    }

    /** The payments of a customer, newest first. */
    List<DecisionView> of(String customer, @Nullable Position after, int limit) {
        return jdbc.sql("""
                        select * from decision
                         where customer_id = :customer
                           and (:at::timestamptz is null or (occurred_at, transaction_id) < (:at::timestamptz, :id))
                         order by occurred_at desc, transaction_id desc limit :limit
                        """)
                .param("customer", customer)
                .param("at", after == null ? null : utc(after.at()))
                .param("id", after == null ? null : after.transactionId())
                .param("limit", limit)
                .query((rs, _) -> view(rs))
                .list();
    }

    private DecisionView view(ResultSet rs) throws SQLException {
        return new DecisionView(
                rs.getString("transaction_id"),
                rs.getString("customer_id"),
                rs.getString("card_id"),
                rs.getLong("amount_cents"),
                rs.getString("currency"),
                instant(rs, "occurred_at"),
                rs.getString("city"),
                rs.getString("country"),
                rs.getString("device_id"),
                rs.getString("merchant_id"),
                instant(rs, "received_at"),
                instant(rs, "decided_at"),
                rs.getString("lateness"),
                rs.getString("outcome"),
                rs.getInt("score"),
                rs.getLong("revision"),
                json.readValue(rs.getString("results"), new TypeReference<>() {}),
                json.readValue(rs.getString("shadows"), new TypeReference<>() {}));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }
}
