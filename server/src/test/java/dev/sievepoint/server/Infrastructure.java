package dev.sievepoint.server;

import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/** Containers shared by all tests of the module. The roles come from the same script that production uses. */
@TestConfiguration(proxyBeanMethods = false)
public class Infrastructure {

    public static final String ADMIN_KEY = "test-admin-key-0123456789-0123456789";

    private static final Network NETWORK = Network.newNetwork();

    @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("sievepoint")
            .withUsername("postgres")
            .withPassword("superuser")
            .withCommand("postgres", "-c", "fsync=off")
            .withEnv("SIEVEPOINT_DB_OWNER_PASSWORD", "owner")
            .withEnv("SIEVEPOINT_DB_APP_PASSWORD", "app")
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("..", "scripts", "db", "init-roles.sh"), 0755),
                    "/docker-entrypoint-initdb.d/10-init-roles.sh");

    @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:4.4.0")
            .withNetwork(NETWORK)
            .withListener("kafka:19092")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")
            .withEnv("KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS", "0");

    @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
    private static final GenericContainer<?> REGISTRY = new GenericContainer<>("confluentinc/cp-schema-registry:8.4.1")
            .withNetwork(NETWORK)
            .withEnv("SCHEMA_REGISTRY_HOST_NAME", "registry")
            .withEnv("SCHEMA_REGISTRY_KAFKASTORE_BOOTSTRAP_SERVERS", "PLAINTEXT://kafka:19092")
            .withExposedPorts(8081)
            .waitingFor(Wait.forHttp("/subjects").withStartupTimeout(Duration.ofMinutes(2)));

    static {
        POSTGRES.start();
        KAFKA.start();
        REGISTRY.start();
        // Every deployment does it again.
        Migration.run(owner());
        Migration.run(owner());
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", kafka()));
                SchemaRegistryClient registry = Schemas.client(registry())) {
            admin.createTopics(List.of(
                            new NewTopic(Topics.DECISIONS, 3, (short) 1),
                            new NewTopic(Topics.LABELS, 1, (short) 1),
                            new NewTopic(Topics.ALERTS, 1, (short) 1),
                            new NewTopic(Topics.RULESETS, 1, (short) 1)))
                    .all()
                    .get();
            Schemas.register(registry);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static Map<String, String> owner() {
        return Map.of(
                "SIEVEPOINT_DB_URL",
                POSTGRES.getJdbcUrl(),
                "SIEVEPOINT_DB_OWNER",
                "sievepoint_owner",
                "SIEVEPOINT_DB_OWNER_PASSWORD",
                "owner",
                "SIEVEPOINT_ADMIN_KEY",
                ADMIN_KEY);
    }

    public static String kafka() {
        return KAFKA.getBootstrapServers();
    }

    public static String registry() {
        return "http://%s:%d".formatted(REGISTRY.getHost(), REGISTRY.getMappedPort(8081));
    }

    /** For what the service itself may not do. */
    public static JdbcClient superuser() {
        return JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), "postgres", "superuser"));
    }

    @Bean
    DynamicPropertyRegistrar connections() {
        return registry -> {
            registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
            registry.add("spring.datasource.username", () -> "sievepoint_app");
            registry.add("spring.datasource.password", () -> "app");
            registry.add("spring.kafka.bootstrap-servers", Infrastructure::kafka);
            registry.add("sievepoint.registry", Infrastructure::registry);
            registry.add("sievepoint.rules.publish", () -> "50ms");
        };
    }
}
