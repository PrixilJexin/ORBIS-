package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class FoundationTest extends AbstractIntegrationTest {

    @Test
    void healthIsUpAndPublic() {
        var res = rest.getForEntity("/actuator/health", String.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).contains("UP");
    }

    @Test
    void protectedEndpointReturns401WithErrorEnvelope() {
        var res = rest.getForEntity("/api/v1/users", String.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(res.getBody()).contains("UNAUTHENTICATED").contains("correlationId");
        assertThat(res.getHeaders().getFirst("X-Correlation-Id")).isNotBlank();
    }

    @Test
    void securityHeadersPresent() {
        var res = rest.getForEntity("/actuator/health", String.class);
        assertThat(res.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(res.getHeaders().getFirst("X-Frame-Options")).isEqualTo("DENY");
    }

    @Test
    void auditLogIsAppendOnly() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO audit_log(id, action, entity_type) VALUES (?, 'TEST', 'X')", id);
        assertThatThrownBy(() -> jdbc.update("UPDATE audit_log SET action='HACK' WHERE id=?", id)).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_log WHERE id=?", id)).hasMessageContaining("append-only");
    }
}
