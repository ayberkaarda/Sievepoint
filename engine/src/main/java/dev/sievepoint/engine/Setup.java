package dev.sievepoint.engine;

import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import io.confluent.kafka.schemaregistry.client.rest.exceptions.RestClientException;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.errors.TopicExistsException;

/** Creates topics and registers schemas. Runs once before the engine and is harmless to run again. */
final class Setup {

    /** Also the most threads that can work at the same time. Cannot be changed later: the state is divided by it. */
    static final int PARTITIONS = 12;

    /** A replay needs the 30 days before the payments that it repeats. */
    private static final Duration KEPT = Duration.ofDays(60);

    private Setup() {}

    static void run(Map<String, String> environment)
            throws IOException, RestClientException, ExecutionException, InterruptedException {
        run(
                environment.getOrDefault("SIEVEPOINT_KAFKA", "localhost:9092"),
                environment.getOrDefault("SIEVEPOINT_REGISTRY", "http://localhost:8085"),
                Short.parseShort(environment.getOrDefault("SIEVEPOINT_REPLICATION", "1")));
    }

    static void run(String kafka, String registryUrl, short replication)
            throws IOException, RestClientException, ExecutionException, InterruptedException {
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka))) {
            List<NewTopic> topics = List.of(
                    topic(Topics.TRANSACTIONS, PARTITIONS, replication),
                    topic(Topics.DECISIONS, PARTITIONS, replication),
                    topic(Topics.DEAD_LETTERS, 1, replication),
                    topic(Topics.LABELS, 1, replication),
                    // Read at once. A week is for an engine that was away.
                    topic(Topics.SIGHTINGS, PARTITIONS, replication, Duration.ofDays(7)),
                    topic(Topics.ALERTS, 1, replication),
                    // Only the newest set matters, and it has to stay for as long as it is live.
                    new NewTopic(Topics.RULESETS, 1, replication)
                            .configs(Map.of(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT)));
            for (NewTopic topic : topics) {
                create(admin, topic);
            }
        }
        try (SchemaRegistryClient registry = Schemas.client(registryUrl)) {
            Schemas.register(registry);
        }
    }

    private static NewTopic topic(String name, int partitions, short replication) {
        return topic(name, partitions, replication, KEPT);
    }

    private static NewTopic topic(String name, int partitions, short replication, Duration kept) {
        return new NewTopic(name, partitions, replication)
                .configs(Map.of(
                        TopicConfig.RETENTION_MS_CONFIG,
                        Long.toString(kept.toMillis()),
                        // The time of the broker, whatever the sender says. Old payments are not deleted at once, and
                        // nobody can move the moment in which we heard of a payment.
                        TopicConfig.MESSAGE_TIMESTAMP_TYPE_CONFIG,
                        "LogAppendTime"));
    }

    private static void create(Admin admin, NewTopic topic) throws ExecutionException, InterruptedException {
        try {
            admin.createTopics(List.of(topic)).all().get();
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof TopicExistsException)) {
                throw e;
            }
        }
    }
}
