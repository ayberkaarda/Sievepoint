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
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.errors.TopicExistsException;

/** Creates topics and registers schemas. Runs once before the engine and is harmless to run again. */
final class Setup {

    /** Also the most threads that can work at the same time. Cannot be changed later: the state is divided by it. */
    static final int PARTITIONS = 12;

    /** Of a record that somebody sends. The default of Kafka. */
    private static final int LARGEST_PAYMENT = 1024 * 1024 + 12;

    /**
     * Of a record that the engine writes. A decision has the headers of the payment and says more, and a dead letter
     * has the reason. If one of them did not fit, its partition would stand still.
     */
    static final int LARGEST_ANSWER = 2 * 1024 * 1024;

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
                    topic(Topics.TRANSACTIONS, PARTITIONS, replication, KEPT, LARGEST_PAYMENT),
                    topic(Topics.DECISIONS, PARTITIONS, replication, KEPT, LARGEST_ANSWER),
                    topic(Topics.DEAD_LETTERS, 1, replication, KEPT, LARGEST_ANSWER),
                    topic(Topics.LABELS, 1, replication, KEPT, LARGEST_PAYMENT),
                    // Read at once. A week is for an engine that was away.
                    topic(Topics.SIGHTINGS, PARTITIONS, replication, Duration.ofDays(7), LARGEST_ANSWER),
                    topic(Topics.ALERTS, 1, replication, KEPT, LARGEST_ANSWER),
                    // Each revision is a key of its own and stays forever: an engine that starts has to find the live
                    // one.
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

    private static NewTopic topic(String name, int partitions, short replication, Duration kept, int largest) {
        return new NewTopic(name, partitions, replication)
                .configs(Map.of(
                        TopicConfig.CLEANUP_POLICY_CONFIG,
                        TopicConfig.CLEANUP_POLICY_DELETE,
                        TopicConfig.RETENTION_MS_CONFIG,
                        Long.toString(kept.toMillis()),
                        TopicConfig.MAX_MESSAGE_BYTES_CONFIG,
                        Integer.toString(largest),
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
            check(admin, topic);
        }
    }

    /** A topic that somebody else made could break every promise of the engine without a word. */
    private static void check(Admin admin, NewTopic wanted) throws ExecutionException, InterruptedException {
        String name = wanted.name();
        int partitions = admin.describeTopics(List.of(name))
                .allTopicNames()
                .get()
                .get(name)
                .partitions()
                .size();
        if (partitions != wanted.numPartitions()) {
            throw new IllegalStateException(
                    "The topic %s has %d partitions and needs %d".formatted(name, partitions, wanted.numPartitions()));
        }
        ConfigResource resource = new ConfigResource(ConfigResource.Type.TOPIC, name);
        Config settings = admin.describeConfigs(List.of(resource)).all().get().get(resource);
        for (Map.Entry<String, String> setting : wanted.configs().entrySet()) {
            String value = settings.get(setting.getKey()).value();
            if (!fits(name, setting.getKey(), value, setting.getValue())) {
                throw new IllegalStateException("The topic %s has %s = %s and needs %s"
                        .formatted(name, setting.getKey(), value, setting.getValue()));
            }
        }
    }

    private static boolean fits(String topic, String setting, String value, String wanted) {
        return switch (setting) {
            // Longer is fine, and -1 is forever.
            case TopicConfig.RETENTION_MS_CONFIG ->
                Long.parseLong(value) == -1 || Long.parseLong(value) >= Long.parseLong(wanted);
            // There must be room for every answer to what comes in, so more is wrong at the one end only.
            case TopicConfig.MAX_MESSAGE_BYTES_CONFIG ->
                topic.equals(Topics.TRANSACTIONS)
                        ? Integer.parseInt(value) <= Integer.parseInt(wanted)
                        : Integer.parseInt(value) >= Integer.parseInt(wanted);
            default -> value.equals(wanted);
        };
    }
}
