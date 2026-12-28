package dev.sievepoint.server.decisions;

import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.Transaction;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
class DecisionStore {

    /** What a rule said about the payment. */
    record ResultView(String ruleId, int version, int points, String status, Map<String, String> facts) {}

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
            List<ResultView> results) {}

    /** Where a page ends. */
    record Position(Instant at, String transactionId) {}

    private final JdbcTemplate batches;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    DecisionStore(JdbcTemplate batches, JdbcClient jdbc, JsonMapper json) {
        this.batches = batches;
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Stores what is not there yet. Kafka may deliver a batch again, and the first decision about a payment stays. */
    void add(List<Decision> decisions) {
        batches.batchUpdate("""
                insert into decision (transaction_id, customer_id, card_id, amount_cents, currency, occurred_at, city,
                                      country, latitude, longitude, device_id, merchant_id, received_at, decided_at,
                                      lateness, outcome, score, revision, results)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                on conflict (transaction_id) do nothing
                """, new BatchPreparedStatementSetter() {
            @Override
            public int getBatchSize() {
                return decisions.size();
            }

            @Override
            public void setValues(PreparedStatement row, int number) throws SQLException {
                fill(row, decisions.get(number));
            }
        });
    }

    private void fill(PreparedStatement row, Decision decision) throws SQLException {
        Transaction payment = decision.getTransaction();
        row.setString(1, payment.getId());
        row.setString(2, payment.getCustomerId());
        row.setString(3, payment.getCardId());
        row.setLong(4, payment.getAmountCents());
        row.setString(5, payment.getCurrency());
        row.setObject(6, utc(payment.getOccurredAt()));
        row.setString(7, payment.getCity());
        row.setString(8, payment.getCountry());
        row.setDouble(9, payment.getLatitude());
        row.setDouble(10, payment.getLongitude());
        row.setString(11, payment.getDeviceId());
        row.setString(12, payment.getMerchantId());
        row.setObject(13, utc(decision.getReceivedAt()));
        row.setObject(14, utc(decision.getDecidedAt()));
        row.setString(15, decision.getLateness().name());
        row.setString(16, decision.getOutcome().name());
        row.setInt(17, decision.getScore());
        row.setLong(18, decision.getRevision());
        row.setString(19, results(decision));
    }

    private String results(Decision decision) {
        return json.writeValueAsString(decision.getResults().stream()
                .map(result -> new ResultView(
                        result.getRuleId(),
                        result.getVersion(),
                        result.getPoints(),
                        result.getStatus().name(),
                        result.getFacts()))
                .toList());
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
                json.readValue(rs.getString("results"), new TypeReference<>() {}));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }
}
