package com.orbis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/** One shared PostgreSQL container for the whole test JVM; each test registers its own uniquely-named tenant. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class AbstractIntegrationTest {
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");
    static final org.testcontainers.containers.GenericContainer<?> S3 = new org.testcontainers.containers.GenericContainer<>("adobe/s3mock:latest")
            .withEnv("COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS", "orbis-documents").withExposedPorts(9090);
    static { PG.start(); S3.start(); }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", PG::getJdbcUrl);
        r.add("spring.datasource.username", PG::getUsername);
        r.add("spring.datasource.password", PG::getPassword);
        r.add("orbis.jwt.secret", () -> "test-secret-test-secret-test-secret-test-secret-1234");
        r.add("orbis.cookie-secure", () -> "false");
        r.add("orbis.mail.async", () -> "false");
        r.add("orbis.integrations.allow-private-targets", () -> "true");
        r.add("orbis.integrations.allow-insecure-urls", () -> "true");
        r.add("orbis.webhooks.dispatch-interval-ms", () -> "3600000");
        r.add("orbis.webhooks.initial-delay-ms", () -> "3600000");
        r.add("orbis.escalation.initial-delay-ms", () -> "3600000");
        r.add("orbis.storage.endpoint", () -> "http://" + S3.getHost() + ":" + S3.getMappedPort(9090));
        r.add("orbis.storage.access-key", () -> "test-access-key");
        r.add("orbis.storage.secret-key", () -> "test-secret-key");
    }

    @Autowired protected TestRestTemplate rest;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected ObjectMapper mapper;
    @Autowired protected PasswordEncoder encoder;

    protected static final String PASSWORD = "S3cure-passw0rd!";

    protected record Login(String token, UUID userId, UUID tenantId, String email, String setCookie) {}

    protected static String uniq() { return UUID.randomUUID().toString().substring(0, 8); }

    protected HttpHeaders bearer(String token) {
        HttpHeaders h = new HttpHeaders();
        if (token != null) h.setBearerAuth(token);
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
    }

    protected ResponseEntity<JsonNode> call(HttpMethod m, String url, String token, Object body) {
        return rest.exchange(url, m, new HttpEntity<>(body, bearer(token)), JsonNode.class);
    }

    protected Login register(String org) {
        String email = "owner-" + uniq() + "@example.com";
        var res = call(HttpMethod.POST, "/api/v1/auth/register", null,
                Map.of("organizationName", org, "country", "DE", "email", email, "fullName", "Owner " + org, "password", PASSWORD));
        if (res.getStatusCode() != HttpStatus.CREATED) throw new IllegalStateException("register failed: " + res);
        return toLogin(res);
    }

    protected Login toLogin(ResponseEntity<JsonNode> res) {
        JsonNode b = res.getBody();
        return new Login(b.get("accessToken").asText(), UUID.fromString(b.at("/user/id").asText()),
                b.at("/user/tenantId").isNull() ? null : UUID.fromString(b.at("/user/tenantId").asText()),
                b.at("/user/email").asText(), res.getHeaders().getFirst(HttpHeaders.SET_COOKIE));
    }

    /** Invites via the API and accepts the invitation, returning the new user's session. */
    protected Login addUser(Login owner, String role) {
        String email = role.toLowerCase() + "-" + uniq() + "@example.com";
        var inv = call(HttpMethod.POST, "/api/v1/organization/invitations", owner.token(), Map.of("email", email, "role", role));
        if (inv.getStatusCode() != HttpStatus.CREATED) throw new IllegalStateException("invite failed: " + inv);
        var acc = call(HttpMethod.POST, "/api/v1/auth/accept-invitation", null,
                Map.of("token", inv.getBody().get("token").asText(), "fullName", role + " user", "password", PASSWORD));
        return toLogin(acc);
    }

    protected Login platformAdmin() {
        String email = "admin-" + uniq() + "@example.com";
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user(id, tenant_id, email, password_hash, full_name) VALUES (?, NULL, ?, ?, 'Platform Admin')", id, email, encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_role(user_id, role) VALUES (?, 'PLATFORM_ADMIN')", id);
        var res = call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("email", email, "password", PASSWORD));
        return toLogin(res);
    }
}
