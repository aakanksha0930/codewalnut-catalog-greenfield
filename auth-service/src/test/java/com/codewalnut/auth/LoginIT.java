package com.codewalnut.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Real HTTP, security filters and MongoDB. Uses a throwaway database that is dropped afterwards. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "app.jwt-secret=" + LoginIT.SECRET)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LoginIT {
    static final String SECRET = "integration-test-signing-key-at-least-32-bytes";

    @DynamicPropertySource
    static void mongo(DynamicPropertyRegistry registry) {
        String base = System.getenv().getOrDefault("TEST_MONGO_URI", "mongodb://localhost:27017");
        String uri = base + "/auth_it_" + UUID.randomUUID().toString().replace("-", "") + "?serverSelectionTimeoutMS=5000";
        registry.add("spring.data.mongodb.uri", () -> uri);
    }

    @LocalServerPort int port;
    @Autowired MongoTemplate mongo;
    @Autowired ObjectMapper json;
    private final HttpClient http = HttpClient.newHttpClient();

    @AfterAll
    void dropDatabase() {
        mongo.getDb().drop();
    }

    @Test
    void seededAccountsReceiveVerifiableTokens() throws Exception {
        assertToken("viewer", "ViewerDemo123!", "VIEWER");
        assertToken("admin", "AdminDemo123!", "ADMIN");
    }

    @Test
    void badCredentialsReturnTheSame401() throws Exception {
        var wrong = login("{\"username\":\"viewer\",\"password\":\"wrong\"}");
        var unknown = login("{\"username\":\"nobody\",\"password\":\"wrong\"}");
        assertEquals(401, wrong.statusCode());
        assertEquals(401, unknown.statusCode());
        assertEquals(withoutTimestamp(wrong.body()), withoutTimestamp(unknown.body()));
    }

    @Test
    void invalidRequestsReturn400() throws Exception {
        for (String body : List.of("{}", "{\"username\":\" \",\"password\":\"x\"}", "{\"username\":\"viewer\",\"password\":\"\"}", "not json")) {
            assertEquals(400, login(body).statusCode(), body);
        }
    }

    private void assertToken(String username, String password, String role) throws Exception {
        var response = login(json.writeValueAsString(new LoginController.LoginRequest(username, password)));
        assertEquals(200, response.statusCode());
        assertFalse(response.body().contains("$2a$"));
        JsonNode body = json.readTree(response.body());
        assertEquals(2, body.size());
        assertEquals(role, body.get("role").asText());

        var key = new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        var token = NimbusJwtDecoder.withSecretKey(key).build().decode(body.get("accessToken").asText());
        assertEquals(username, token.getSubject());
        assertEquals("codewalnut-catalog", token.getClaimAsString("iss"));
        assertEquals(List.of(role), token.getClaimAsStringList("roles"));
        assertEquals(Duration.ofMinutes(30), Duration.between(token.getIssuedAt(), token.getExpiresAt()));
    }

    private JsonNode withoutTimestamp(String body) throws Exception {
        return ((com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(body)).without("timestamp");
    }

    private HttpResponse<String> login(String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/login"))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
