package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;

/** Behind nginx and a load balancer the TCP peer is always the proxy; limits must follow the forwarded client address. */
@TestPropertySource(properties = {"orbis.rate-limit.auth-per-minute=3", "orbis.rate-limit.login-per-account-per-minute=4"})
class ProxyHeadersTest extends AbstractIntegrationTest {
    // unique per test, so the per-account limit of one test cannot leak into another
    private final String email = "nobody-" + java.util.UUID.randomUUID() + "@example.com";

    private HttpStatus attempt(String clientIp) {
        return attemptFor(email, clientIp);
    }


    @Test
    void loginRateLimitIsPerForwardedClientNotPerProxy() {
        for (int i = 0; i < 3; i++) assertThat(attempt("203.0.113.5")).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(attempt("203.0.113.5")).as("same client over the limit").isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(attempt("203.0.113.6")).as("a different client behind the same proxy is unaffected").isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void spoofedLeftmostForwardedEntriesDoNotHelpAnAttacker() {
        // The proxy appends the real peer last; entries the client invented sit to the left and are not trusted.
        for (int i = 0; i < 3; i++) assertThat(attempt("198.51.100." + i + ", 203.0.113.50")).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(attempt("198.51.100.99, 203.0.113.50")).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    void passwordGuessingAgainstOneAccountIsSlowedEvenFromManyAddresses() {
        HttpStatus last = null;
        for (int i = 0; i < 5; i++) last = attemptFor("victim@example.com", "192.0.2." + (10 + i));
        assertThat(last).as("fifth attempt on the same account from a fresh address").isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(attemptFor("someone-else@example.com", "192.0.2.99")).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private HttpStatus attemptFor(String email, String clientIp) {
        HttpHeaders h = new HttpHeaders();
        h.set("X-Forwarded-For", clientIp);
        h.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        return HttpStatus.valueOf(rest.exchange("/api/v1/auth/login", HttpMethod.POST, new HttpEntity<>(Map.of("email", email, "password", "wrong-password-123"), h), String.class).getStatusCode().value());
    }
}
