package dev.sievepoint.engine;

import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import io.confluent.kafka.schemaregistry.client.rest.exceptions.RestClientException;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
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

    /** Of a record that is put aside. More than Kafka takes in the topic of payments, so there is room for the reason. */
    static final int LARGEST_LETTER = 2 * 1024 * 1024;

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
                    topic(
                            Topics.DEAD_LETTERS,
                            1,
                            replication,
                            KEPT,
                            Map.of(TopicConfig.MAX_MESSAGE_BYTES_CONFIG, Integer.toString(LARGEST_LETTER))),
                    topic(Topics.LABELS, 1, replication),
                    // Read at once. A week is for an engine that was away.
                    topic(Topics.SIGHTINGS, PARTITIONS, replication, Duration.ofDays(7), Map.of()),
                    topic(Topics.ALERTS, 1, replication),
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

    private static NewTopic topic(String name, int partitions, short replication) {
        return topic(name, partitions, replication, KEPT, Map.of());
    }

    private static NewTopic topic(
            String name, int partitions, short replication, Duration kept, Map<String, String> more) {
        Map<String, String> settings = new HashMap<>(more);
        settings.put(TopicConfig.RETENTION_MS_CONFIG, Long.toString(kept.toMillis()));
        // The time of the broker, whatever the sender says. Old payments are not deleted at once, and nobody can move
        // the moment in which we heard of a payment.
        settings.put(TopicConfig.MESSAGE_TIMESTAMP_TYPE_CONFIG, "LogAppendTime");
        return new NewTopic(name, partitions, replication).configs(settings);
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
        for (String setting : List.of(TopicConfig.MESSAGE_TIMESTAMP_TYPE_CONFIG, TopicConfig.CLEANUP_POLICY_CONFIG)) {
            String value = wanted.configs().get(setting);
            if (value != null && !value.equals(settings.get(setting).value())) {
                throw new IllegalStateException("The topic %s has %s = %s and needs %s"
                        .formatted(name, setting, settings.get(setting).value(), value));
            }
        }
    }
}
