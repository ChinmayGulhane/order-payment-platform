package com.example.shop.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

class OrderDatabaseIT extends PostgresTestBase {

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void isReadyWhenDatabaseIsUp() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var uri = URI.create("http://localhost:" + port + "/actuator/health/readiness");
            var response = client.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
        }
    }

    @Test
    void applicationCanAppendToAuditLog() {
        int inserted = jdbc.update("""
                INSERT INTO audit_log (actor, action, target_type, target_id, result)
                VALUES ('test', 'CREATE', 'order', '1', 'SUCCESS')""");
        assertThat(inserted).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE audit_log SET actor = 'someone-else'",
            "DELETE FROM audit_log",
            "TRUNCATE audit_log",
            "DROP TABLE audit_log",
            "CREATE TABLE sneaky (id int)"
    })
    void applicationCannotRewriteHistoryOrSchema(String sql) {
        // 42501 is PostgreSQL's insufficient_privilege code.
        assertThatThrownBy(() -> jdbc.execute(sql))
                .rootCause()
                .hasFieldOrPropertyWithValue("SQLState", "42501");
    }
}
