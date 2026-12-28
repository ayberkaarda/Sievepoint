package dev.sievepoint.server.rules;

import dev.sievepoint.domain.Limits;
import dev.sievepoint.domain.Rule;
import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.schemas.Conditions;
import dev.sievepoint.schemas.Conditions.Kind;
import dev.sievepoint.server.rules.RuleHistory.Change;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
class RuleStore {

    /** Any number, as long as nobody else in this database uses it. */
    private static final long CHANGING = 5_001;

    private static final long PUBLISHING = 5_002;

    /** How a version takes part in a revision. */
    enum Mode {
        LIVE,
        SHADOW
    }

    record RuleRow(String id, Kind kind, String description, Instant createdAt) {}

    record VersionRow(Rule rule, String note, String createdBy, Instant createdAt) {}

    record RevisionRow(
            long revision,
            Action action,
            @Nullable String ruleId,
            int review,
            int decline,
            String createdBy,
            Instant createdAt,
            @Nullable Instant publishedAt) {}

    private final JdbcClient jdbc;
    private final JsonMapper json;

    RuleStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** One change after the other. Readers and the publisher do not wait. */
    void lockChanges() {
        jdbc.sql("select pg_advisory_xact_lock(:lock)")
                .param("lock", CHANGING)
                .query((_, _) -> 0)
                .single();
    }

    /** Whether this instance may publish until the end of the transaction. */
    boolean tryLockPublishing() {
        return jdbc.sql("select pg_try_advisory_xact_lock(:lock)")
                .param("lock", PUBLISHING)
                .query(Boolean.class)
                .single();
    }

    void addRule(String id, Kind kind, String description) {
        jdbc.sql("insert into rule (id, kind, description) values (:id, :kind, :description)")
                .param("id", id)
                .param("kind", kind.name())
                .param("description", description)
                .update();
    }

    void addVersion(Rule rule, String note, String author) {
        jdbc.sql("""
                        insert into rule_version (rule_id, version, points, parameters, note, created_by)
                        values (:rule, :version, :points, :parameters::jsonb, :note, :author)
                        """)
                .param("rule", rule.id())
                .param("version", rule.version())
                .param("points", rule.points())
                .param("parameters", json.writeValueAsString(Conditions.parameters(rule.condition())))
                .param("note", note)
                .param("author", author)
                .update();
    }

    List<RuleRow> rules() {
        return jdbc.sql("select id, kind, description, created_at from rule order by id")
                .query((rs, _) -> rule(rs))
                .list();
    }

    Optional<RuleRow> rule(String id) {
        return jdbc.sql("select id, kind, description, created_at from rule where id = :id")
                .param("id", id)
                .query((rs, _) -> rule(rs))
                .optional();
    }

    private static RuleRow rule(ResultSet rs) throws SQLException {
        return new RuleRow(
                rs.getString("id"),
                Kind.valueOf(rs.getString("kind")),
                rs.getString("description"),
                instant(rs, "created_at"));
    }

    /** Newest first. */
    List<VersionRow> versions(String rule) {
        return jdbc.sql("""
                        select v.*, r.kind from rule_version v join rule r on r.id = v.rule_id
                         where rule_id = :rule order by version desc
                        """)
                .param("rule", rule)
                .query((rs, _) -> new VersionRow(
                        version(rs), rs.getString("note"), rs.getString("created_by"), instant(rs, "created_at")))
                .list();
    }

    private Rule version(ResultSet rs) throws SQLException {
        Map<String, String> parameters = json.readValue(rs.getString("parameters"), new TypeReference<>() {});
        return new Rule(
                rs.getString("rule_id"),
                rs.getInt("version"),
                rs.getInt("points"),
                Conditions.of(rs.getString("kind"), parameters));
    }

    /** When which version of a rule was live, or in shadow. */
    RuleHistory history(String rule, Mode mode) {
        return RuleHistory.of(jdbc.sql("""
                        select created_at, action, version from (
                            select r.revision, r.created_at, r.action, m.version,
                                   lag(m.version) over (order by r.revision) as before
                              from revision r left join revision_rule m on m.revision = r.revision and m.rule_id = :rule
                                                                                     and m.mode = :mode
                        ) changes where version is distinct from before order by revision
                        """)
                .param("rule", rule)
                .param("mode", mode.name())
                .query((rs, _) -> new Change(
                        instant(rs, "created_at"),
                        Action.valueOf(rs.getString("action")),
                        rs.getObject("version", Integer.class)))
                .list());
    }

    void addRevision(Ruleset ruleset, Action action, @Nullable String rule, String author) {
        jdbc.sql("""
                        insert into revision (revision, action, rule_id, review_from, decline_from, created_by)
                        values (:revision, :action, :rule, :review, :decline, :author)
                        """)
                .param("revision", ruleset.revision())
                .param("action", action.name())
                .param("rule", rule)
                .param("review", ruleset.limits().review())
                .param("decline", ruleset.limits().decline())
                .param("author", author)
                .update();
        ruleset.rules().forEach(member -> addMember(ruleset.revision(), Mode.LIVE, member));
        ruleset.shadows().forEach(member -> addMember(ruleset.revision(), Mode.SHADOW, member));
    }

    private void addMember(long revision, Mode mode, Rule member) {
        jdbc.sql("""
                        insert into revision_rule (revision, mode, rule_id, version)
                        values (:revision, :mode, :rule, :version)
                        """)
                .param("revision", revision)
                .param("mode", mode.name())
                .param("rule", member.id())
                .param("version", member.version())
                .update();
    }

    Optional<RevisionRow> newest() {
        return revisions(null, 1).stream().findFirst();
    }

    /** Newest first. */
    List<RevisionRow> revisions(@Nullable Long before, int limit) {
        return jdbc.sql("""
                        select * from revision where :before::bigint is null or revision < :before
                         order by revision desc limit :limit
                        """)
                .param("before", before)
                .param("limit", limit)
                .query((rs, _) -> revision(rs))
                .list();
    }

    /** What the engines were not told yet, oldest first. */
    List<RevisionRow> unpublished() {
        return jdbc.sql("select * from revision where published_at is null order by revision")
                .query((rs, _) -> revision(rs))
                .list();
    }

    void published(long revision) {
        jdbc.sql("update revision set published_at = now() where revision = :revision")
                .param("revision", revision)
                .update();
    }

    /** The whole set of a revision. */
    Ruleset ruleset(RevisionRow row) {
        return new Ruleset(
                row.revision(),
                new Limits(row.review(), row.decline()),
                members(row.revision(), Mode.LIVE),
                members(row.revision(), Mode.SHADOW));
    }

    private List<Rule> members(long revision, Mode mode) {
        return jdbc.sql("""
                        select v.*, r.kind from revision_rule m
                          join rule_version v on v.rule_id = m.rule_id and v.version = m.version
                          join rule r on r.id = m.rule_id
                         where m.revision = :revision and m.mode = :mode
                        """)
                .param("revision", revision)
                .param("mode", mode.name())
                .query((rs, _) -> version(rs))
                .list();
    }

    private static RevisionRow revision(ResultSet rs) throws SQLException {
        return new RevisionRow(
                rs.getLong("revision"),
                Action.valueOf(rs.getString("action")),
                rs.getString("rule_id"),
                rs.getInt("review_from"),
                rs.getInt("decline_from"),
                rs.getString("created_by"),
                instant(rs, "created_at"),
                rs.getObject("published_at") == null ? null : instant(rs, "published_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }
}
