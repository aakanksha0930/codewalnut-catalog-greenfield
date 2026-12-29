package com.codewalnut.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Real HTTP, signed tokens, security filters and MongoDB. Uses a throwaway database that is dropped afterwards. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "app.jwt-secret=" + CatalogIT.SECRET)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CatalogIT {
    static final String SECRET = "integration-test-signing-key-at-least-32-bytes";
    static final String ISSUER = "codewalnut-catalog";

    @DynamicPropertySource
    static void mongo(DynamicPropertyRegistry registry) {
        String base = System.getenv().getOrDefault("TEST_MONGO_URI", "mongodb://localhost:27017");
        String uri = base + "/catalog_it_" + UUID.randomUUID().toString().replace("-", "") + "?serverSelectionTimeoutMS=5000";
        registry.add("spring.data.mongodb.uri", () -> uri);
    }

    @LocalServerPort int port;
    @Autowired MongoTemplate mongo;
    @Autowired ObjectMapper json;
    private final HttpClient http = HttpClient.newHttpClient();
    private String viewer;
    private String admin;

    @BeforeEach
    void seed() throws Exception {
        mongo.remove(new Query(), Product.class); // keeps the indexes created at startup
        // Inserted out of order so that a missing sort is detected.
        mongo.insertAll(List.of(
            product("FIX-003", "Alpha Driver", "TOOLS", 9000, true),
            product("FIX-002", "Alpha Drill", "TOOLS", 12000, true),
            product("FIX-001", "Alpha Drill", "TOOLS", 10000, true),
            product("FIX-004", "Alpha Hidden", "TOOLS", 5000, false),
            product("FIX-005", "A+B Adapter", "ELECTRONICS", 7000, true),
            product("FIX-006", "AB Adapter", "ELECTRONICS", 6000, true),
            product("FIX-007", "Alpha Notebook", "OFFICE", 1300, true)));
        viewer = token(SECRET, ISSUER, 600, "VIEWER");
        admin = token(SECRET, ISSUER, 600, "ADMIN");
    }

    @AfterAll
    void dropDatabase() {
        mongo.getDb().drop();
    }

    @Test
    void rejectsMissingInvalidAndExpiredTokens() throws Exception {
        assertEquals(401, get("", null).statusCode());
        assertEquals(401, get("", "not-a-jwt").statusCode());
        assertEquals(401, get("", token("another-signing-key-that-is-32-bytes-long!", ISSUER, 600, "ADMIN")).statusCode());
        assertEquals(401, get("", token(SECRET, "someone-else", 600, "ADMIN")).statusCode());
        assertEquals(401, get("", token(SECRET, ISSUER, -3600, "ADMIN")).statusCode());
        assertEquals(401, patch("FIX-001", "{\"active\":false}", null).statusCode());
        assertEquals(403, get("", token(SECRET, ISSUER, 600, "OTHER")).statusCode());
    }

    @Test
    void searchNormalizesFiltersAndSorts() throws Exception {
        JsonNode tools = search("?q=%20ALPHA%20&category=TOOLS");
        assertEquals(List.of("FIX-001", "FIX-002", "FIX-003"), ids(tools));
        assertEquals(4, tools.get("items").get(0).size()); // id, name, category, priceCents only
        assertEquals(List.of("FIX-007"), ids(search("?q=alpha&category=OFFICE")));
        assertEquals(6, search("").get("total").asInt()); // hidden product excluded
    }

    @Test
    void regexCharactersAreLiteral() throws Exception {
        assertEquals(List.of("FIX-005"), ids(search("?q=A%2BB")));
        JsonNode none = search("?q=.*");
        assertEquals(0, none.get("total").asInt());
        assertEquals(0, none.get("totalPages").asInt());
        assertEquals(0, search("?q=%5CE.*").get("total").asInt()); // \E must not end the quoting
    }

    @Test
    void paginatesWithExactTotals() throws Exception {
        String base = "?q=alpha&category=TOOLS&size=2&page=";
        JsonNode first = search(base + 0);
        assertEquals(List.of("FIX-001", "FIX-002"), ids(first));
        assertEquals(3, first.get("total").asInt());
        assertEquals(2, first.get("totalPages").asInt());
        assertEquals(List.of("FIX-003"), ids(search(base + 1)));
        JsonNode beyond = search(base + 2);
        assertEquals(List.of(), ids(beyond));
        assertEquals(3, beyond.get("total").asInt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"?category=TO", "?category=tools", "?page=-1", "?page=1001", "?page=x", "?size=0", "?size=101", "?size=x", "?q=a%00b"})
    void invalidSearchReturns400(String query) throws Exception {
        assertEquals(400, get(query, viewer).statusCode());
    }

    @Test
    void queryLengthIsMeasuredAfterTrimming() throws Exception {
        assertEquals(400, get("?q=" + "x".repeat(81), viewer).statusCode());
        assertEquals(200, get("?q=%20" + "x".repeat(80) + "%20", viewer).statusCode());
    }

    @Test
    void onlyAdminCanHideAndRestoreProducts() throws Exception {
        assertEquals(403, patch("FIX-003", "{\"active\":false}", viewer).statusCode());
        assertEquals(3, search("?q=alpha&category=TOOLS").get("total").asInt());

        Document before = mongo.getCollection("products").find(new Document("_id", "FIX-003")).first();
        assertEquals(204, patch("FIX-003", "{\"active\":false}", admin).statusCode());
        assertEquals(204, patch("FIX-003", "{\"active\":false}", admin).statusCode()); // idempotent
        assertEquals(List.of("FIX-001", "FIX-002"), ids(search("?q=alpha&category=TOOLS")));
        assertEquals(204, patch("FIX-003", "{\"active\":true}", admin).statusCode());
        assertEquals(before, mongo.getCollection("products").find(new Document("_id", "FIX-003")).first());

        assertEquals(404, patch("NOPE", "{\"active\":false}", admin).statusCode());
        assertEquals(400, patch("FIX-003", "{\"active\":\"false\"}", admin).statusCode());
    }

    @Test
    void searchesUseIndexesWithoutAnInMemorySort() {
        var prefix = Pattern.compile("^" + Pattern.quote("alpha"));
        assertIndexed(new Document("active", true), "active_nameKey_id");
        assertIndexed(new Document("active", true).append("nameKey", prefix), "active_nameKey_id");
        assertIndexed(new Document("active", true).append("nameKey", prefix).append("category", "TOOLS"), "active_category_nameKey_id");
    }

    private void assertIndexed(Document filter, String index) {
        var find = new Document("find", "products").append("filter", filter)
            .append("sort", new Document("nameKey", 1).append("_id", 1)).append("limit", 20);
        String plan = mongo.getDb().runCommand(new Document("explain", find).append("verbosity", "queryPlanner"))
            .get("queryPlanner", Document.class).get("winningPlan", Document.class).toJson();
        assertTrue(plan.contains("\"indexName\": \"" + index + "\""), plan);
        assertFalse(plan.contains("\"stage\": \"SORT\""), plan);
        assertFalse(plan.contains("COLLSCAN"), plan);
    }

    private static Product product(String id, String name, String category, long cents, boolean active) {
        return new Product(id, name, name.toLowerCase(java.util.Locale.ROOT), category, cents, active);
    }

    private static String token(String secret, String issuer, long expiresInSeconds, String role) throws Exception {
        Instant expiry = Instant.now().plusSeconds(expiresInSeconds);
        var claims = new JWTClaimsSet.Builder().subject("test").issuer(issuer).claim("roles", List.of(role))
            .issueTime(Date.from(expiry.minusSeconds(1800))).expirationTime(Date.from(expiry)).build();
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
        return jwt.serialize();
    }

    private JsonNode search(String query) throws Exception {
        var response = get(query, viewer);
        assertEquals(200, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private static List<String> ids(JsonNode response) {
        var ids = new ArrayList<String>();
        response.get("items").forEach(item -> ids.add(item.get("id").asText()));
        return ids;
    }

    private HttpResponse<String> get(String query, String token) throws Exception {
        return send(HttpRequest.newBuilder(uri("/search" + query)).GET(), token);
    }

    private HttpResponse<String> patch(String id, String body, String token) throws Exception {
        return send(HttpRequest.newBuilder(uri("/" + id + "/visibility")).header("Content-Type", "application/json")
            .method("PATCH", HttpRequest.BodyPublishers.ofString(body)), token);
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + "/api/products" + path);
    }

    private HttpResponse<String> send(HttpRequest.Builder request, String token) throws Exception {
        if (token != null) request.header("Authorization", "Bearer " + token);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
