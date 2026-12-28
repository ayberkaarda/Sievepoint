package dev.sievepoint.server.access;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ApiKeys {

    /** A key without its secret. */
    record KeyView(String id, String name, Role role, Instant createdAt) {}

    /** Any number, as long as nobody else in this database uses it. */
    private static final long CHANGING = 5_000;

    private final JdbcClient jdbc;

    ApiKeys(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Who the secret belongs to, unless it is unknown or revoked. */
    Optional<Caller> caller(String secret) {
        return jdbc.sql("select id, name, role from api_key where hash = :hash and revoked_at is null")
                .param("hash", NewKey.hash(secret))
                .query((rs, _) ->
                        new Caller(rs.getString("id"), rs.getString("name"), Role.valueOf(rs.getString("role"))))
                .optional();
    }

    void add(NewKey key, String name, Role role) {
        jdbc.sql("insert into api_key (id, name, role, hash) values (:id, :name, :role, :hash)")
                .param("id", key.id())
                .param("name", name)
                .param("role", role.name())
                .param("hash", key.hash())
                .update();
    }

    void revoke(String id) {
        jdbc.sql("update api_key set revoked_at = now() where id = :id and revoked_at is null")
                .param("id", id)
                .update();
    }

    /** The keys that work, oldest first. */
    List<KeyView> list() {
        return jdbc.sql(
                        "select id, name, role, created_at from api_key where revoked_at is null order by created_at, id")
                .query((rs, _) -> new KeyView(
                        rs.getString("id"),
                        rs.getString("name"),
                        Role.valueOf(rs.getString("role")),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /** Makes others who want to change keys wait, so that the last one for admins stays. */
    void lock() {
        jdbc.sql("select pg_advisory_xact_lock(:lock)")
                .param("lock", CHANGING)
                .query((_, _) -> 0)
                .single();
    }
}
