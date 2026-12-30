package com.example.shop.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * One PostgreSQL per test JVM, prepared by the same script as Compose, so the tested permissions are the deployed ones.
 * Testcontainers starts it and removes it when the JVM exits. Without Docker, set TEST_POSTGRES_PORT and
 * TEST_SECRETS_DIR to use a local, disposable server already prepared with infra/postgres/init/01-databases.sh.
 */
public final class TestPostgres {

    private record Server(String host, int port, Map<String, String> passwords) {
    }

    private static final List<String> ROLES = List.of("order_owner", "order_app", "inventory_owner", "inventory_app",
            "payment_owner", "payment_app", "keycloak");
    private static final Server SERVER = System.getenv("TEST_POSTGRES_PORT") == null ? container() : local();

    private TestPostgres() {
    }

    public static void register(DynamicPropertyRegistry registry, String database, String rolePrefix) {
        registry.add("spring.datasource.url",
                () -> "jdbc:postgresql://%s:%d/%s".formatted(SERVER.host(), SERVER.port(), database));
        registry.add("spring.datasource.password", () -> SERVER.passwords().get(rolePrefix + "_app"));
        registry.add("spring.flyway.password", () -> SERVER.passwords().get(rolePrefix + "_owner"));
    }

    private static Server local() {
        var passwords = new HashMap<String, String>();
        for (String role : ROLES) {
            try {
                passwords.put(role, Files.readString(
                        Path.of(System.getenv("TEST_SECRETS_DIR"), role + "_password")).strip());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return new Server("127.0.0.1", Integer.parseInt(System.getenv("TEST_POSTGRES_PORT")), passwords);
    }

    @SuppressWarnings("resource") // Testcontainers removes it when the JVM exits.
    private static Server container() {
        var passwords = new HashMap<String, String>();
        var postgres = new PostgreSQLContainer("postgres:18.7-alpine")
                .withCopyFileToContainer(
                        MountableFile.forHostPath(Path.of("../../infra/postgres/init/01-databases.sh"), 0555),
                        "/docker-entrypoint-initdb.d/01-databases.sh");
        for (String role : ROLES) {
            passwords.put(role, UUID.randomUUID().toString());
            postgres.withCopyToContainer(Transferable.of(passwords.get(role), 0444),
                    "/run/secrets/" + role + "_password");
        }
        postgres.start();
        return new Server(postgres.getHost(), postgres.getMappedPort(5432), passwords);
    }
}
