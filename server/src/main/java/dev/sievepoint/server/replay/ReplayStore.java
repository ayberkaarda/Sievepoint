package dev.sievepoint.server.replay;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Repository
class ReplayStore {

    static final int MOST_ATTEMPTS = 3;

    enum State {
        QUEUED,
        RUNNING,
        DONE,
        FAILED
    }

    /** @param payments how many were decided again so far */
    record ReplayRow(
            long id,
            @Nullable String ruleId,
            @Nullable Integer version,
            @Nullable Instant from,
            @Nullable Instant until,
            State state,
            String createdBy,
            Instant createdAt,
            @Nullable Instant startedAt,
            @Nullable Instant finishedAt,
            int attempt,
            long payments,
            @Nullable ReplayReport report,
            @Nullable String error) {}

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ReplayStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Returns nothing if there are enough. Several requests at once wait for each other. */
    @Transactional
    Optional<Long> add(
            @Nullable String rule,
            @Nullable Integer version,
            @Nullable Instant from,
            @Nullable Instant until,
            String by,
            int most) {
        jdbc.sql("select pg_advisory_xact_lock(5003)").query((_, _) -> 0).single();
        return waiting() < most ? Optional.of(add(rule, version, from, until, by)) : Optional.empty();
    }

    private long add(
            @Nullable String rule,
            @Nullable Integer version,
            @Nullable Instant from,
            @Nullable Instant until,
            String by) {
        return jdbc.sql("""
                        insert into replay (rule_id, version, from_time, until_time, created_by)
                        values (:rule, :version, :from, :until, :by) returning id
                        """)
                .param("rule", rule)
                .param("version", version)
                .param("from", utc(from))
                .param("until", utc(until))
                .param("by", by)
                .query(Long.class)
                .single();
    }

    private long waiting() {
        return jdbc.sql("select count(*) from replay where state in ('QUEUED', 'RUNNING')")
                .query(Long.class)
                .single();
    }

    /** The oldest one that nobody works on, or not any more. */
    Optional<ReplayRow> claim(Duration silence) {
        return jdbc.sql("""
                        update replay set state = 'RUNNING', attempt = attempt + 1, payments = 0,
                                          started_at = now(), seen_at = now()
                         where id = (select id from replay
                                      where state = 'QUEUED'
                                         or (state = 'RUNNING' and seen_at < now() - make_interval(secs => :silence))
                                      order by id limit 1 for update skip locked)
                        returning *
                        """)
                .param("silence", silence.toSeconds())
                .query((rs, _) -> row(rs))
                .optional();
    }

    /** Says that somebody still works on it. Returns false if it belongs to somebody else by now. */
    boolean seen(ReplayRow replay, long payments) {
        return jdbc.sql("""
                        update replay set seen_at = now(), payments = greatest(payments, :payments)
                         where id = :id and attempt = :attempt and state = 'RUNNING'
                        """)
                        .param("id", replay.id())
                        .param("attempt", replay.attempt())
                        .param("payments", payments)
                        .update()
                == 1;
    }

    void done(ReplayRow replay, ReplayReport report) {
        finish(replay, State.DONE, report.payments(), json.writeValueAsString(report), null);
    }

    void failed(ReplayRow replay, String error) {
        finish(replay, State.FAILED, 0, null, error);
    }

    private void finish(ReplayRow replay, State state, long payments, @Nullable String report, @Nullable String error) {
        jdbc.sql("""
                        update replay set state = :state, finished_at = now(), report = :report::jsonb, error = :error,
                                          payments = greatest(payments, :payments)
                         where id = :id and attempt = :attempt and state = 'RUNNING'
                        """)
                .param("id", replay.id())
                .param("attempt", replay.attempt())
                .param("state", state.name())
                .param("payments", payments)
                .param("report", report)
                .param("error", error)
                .update();
    }

    Optional<ReplayRow> find(long id) {
        return jdbc.sql("select * from replay where id = :id")
                .param("id", id)
                .query((rs, _) -> row(rs))
                .optional();
    }

    /** Newest first. */
    List<ReplayRow> newest(int limit) {
        return jdbc.sql("select * from replay order by id desc limit :limit")
                .param("limit", limit)
                .query((rs, _) -> row(rs))
                .list();
    }

    Set<String> fraud() {
        return new HashSet<>(
                jdbc.sql("select transaction_id from label").query(String.class).list());
    }

    private ReplayRow row(ResultSet rs) throws SQLException {
        String report = rs.getString("report");
        return new ReplayRow(
                rs.getLong("id"),
                rs.getString("rule_id"),
                rs.getObject("version", Integer.class),
                instant(rs, "from_time"),
                instant(rs, "until_time"),
                State.valueOf(rs.getString("state")),
                rs.getString("created_by"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                instant(rs, "started_at"),
                instant(rs, "finished_at"),
                rs.getInt("attempt"),
                rs.getLong("payments"),
                report == null ? null : json.readValue(report, ReplayReport.class),
                rs.getString("error"));
    }

    private static @Nullable OffsetDateTime utc(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
