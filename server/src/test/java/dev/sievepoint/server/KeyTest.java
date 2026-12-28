package dev.sievepoint.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class KeyTest {

    @Autowired
    Api api;

    @Test
    void nobodyGetsInWithoutAKey() {
        assertThat(api.anybody().get("/v1/rules").problem(401)).isEqualTo("unauthenticated");
        assertThat(api.anybody().get("/v1/anything").problem(401)).isEqualTo("unauthenticated");
    }

    @Test
    void onlyAdminsChangeRulesAndKeys() {
        for (String role : new String[] {"READER", "ANALYST"}) {
            Api.Client client = api.with(role);
            assertThat(client.get("/v1/me").expect(200).text("role")).isEqualTo(role);
            client.get("/v1/rules").expect(200);
            for (String path : new String[] {"/v1/cases", "/v1/replays"}) {
                assertThat(client.get(path).status()).isEqualTo(role.equals("READER") ? 403 : 200);
            }
            assertThat(client.get("/v1/keys").problem(403)).isEqualTo("forbidden");
            assertThat(client.post("/v1/rules/amount/retire", Map.of("revision", 1))
                            .problem(403))
                    .isEqualTo("forbidden");
            assertThat(client.send(HttpMethod.PUT, "/v1/ruleset/limits", Map.of())
                            .problem(403))
                    .isEqualTo("forbidden");
        }
    }

    @Test
    void aRevokedKeyIsUselessAtOnce() {
        JsonNode created = api.admin()
                .post("/v1/keys", Map.of("name", "for a day", "role", "READER"))
                .expect(201)
                .body();
        String id = created.path("id").asString();
        Api.Client holder = api.holding(created.path("secret").asString());
        holder.get("/v1/rules").expect(200);
        api.admin().send(HttpMethod.DELETE, "/v1/keys/" + id, null).expect(204);
        assertThat(holder.get("/v1/rules").problem(401)).isEqualTo("unauthenticated");

        assertThat(api.admin().send(HttpMethod.DELETE, "/v1/keys/" + id, null).problem(404))
                .isEqualTo("not_found");
        assertThat(api.admin().get("/v1/keys").body().toString()).doesNotContain(id);
    }

    @Test
    void theLastAdminStays() {
        String id = api.admin().get("/v1/me").text("keyId");
        assertThat(api.admin().send(HttpMethod.DELETE, "/v1/keys/" + id, null).problem(409))
                .isEqualTo("last_admin_key");
    }
}
