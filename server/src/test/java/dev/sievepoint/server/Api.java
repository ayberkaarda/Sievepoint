package dev.sievepoint.server;

import java.net.URI;
import java.util.Map;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls the HTTP API the way a client does. */
@TestComponent
public class Api {

    private final MockMvcTester mvc;
    private final JsonMapper json;

    Api(MockMvc mvc, JsonMapper json) {
        this.mvc = MockMvcTester.create(mvc);
        this.json = json;
    }

    public record Response(int status, JsonNode body) {

        public Response expect(int expected) {
            if (status != expected) {
                throw new AssertionError("Expected %d but got %d: %s".formatted(expected, status, body));
            }
            return this;
        }

        public String text(String field) {
            return body.path(field).asString("");
        }

        /** Expects a problem and returns its code. */
        public String problem(int expected) {
            return expect(expected).text("code");
        }
    }

    public Client admin() {
        return new Client(Infrastructure.ADMIN_KEY);
    }

    /** Somebody without a key. */
    public Client anybody() {
        return new Client("");
    }

    public Client holding(String secret) {
        return new Client(secret);
    }

    /** Somebody with a new key. */
    public Client with(String role) {
        return new Client(admin().post("/v1/keys", Map.of("name", "a " + role, "role", role))
                .expect(201)
                .text("secret"));
    }

    public final class Client {

        private final String secret;

        private Client(String secret) {
            this.secret = secret;
        }

        public Response send(HttpMethod method, String path, Object body) {
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(method, URI.create(path));
            if (!secret.isEmpty()) {
                request.header(HttpHeaders.AUTHORIZATION, "Bearer " + secret);
            }
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON)
                        .content(body instanceof String text ? text : json.writeValueAsString(body));
            }
            MvcTestResult result = mvc.perform(request);
            if (result.getUnresolvedException() != null) {
                throw new AssertionError(result.getUnresolvedException());
            }
            byte[] content = result.getResponse().getContentAsByteArray();
            return new Response(
                    result.getResponse().getStatus(), content.length == 0 ? json.nullNode() : json.readTree(content));
        }

        public Response get(String path) {
            return send(HttpMethod.GET, path, null);
        }

        public Response post(String path, Object body) {
            return send(HttpMethod.POST, path, body);
        }
    }
}
