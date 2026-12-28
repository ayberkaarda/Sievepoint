package dev.sievepoint.generator;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.PaymentReader;
import dev.sievepoint.schemas.PaymentReader.Refused;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.Deserializer;

/** Compares what went into the engine with what came out, without trusting anything that the engine says. */
final class Audit {

    private static final Duration PATIENCE = Duration.ofMinutes(3);

    private final Settings settings;
    private final SchemaRegistryClient registry;

    private Audit(Settings settings, SchemaRegistryClient registry) {
        this.settings = settings;
        this.registry = registry;
    }

    /** Returns whether every payment has exactly one decision and everything else is among the dead letters. */
    static boolean run(Settings settings) throws IOException, InterruptedException {
        try (SchemaRegistryClient registry = Schemas.client(settings.registry())) {
            return new Audit(settings, registry).run();
        }
    }

    /** Waits until everything is decided that is in the topic now. */
    static void waitForTheEngine(Settings settings) throws IOException, InterruptedException {
        try (SchemaRegistryClient registry = Schemas.client(settings.registry())) {
            Audit audit = new Audit(settings, registry);
            try (Reader reader = audit.new Reader(Topics.TRANSACTIONS)) {
                audit.waitForTheEngine(reader.ends());
            }
        }
    }

    private boolean run() throws InterruptedException {
        Set<String> sent = new HashSet<>();
        long[] refused = new long[1];
        Map<TopicPartition, Long> ends;
        try (Reader reader = new Reader(Topics.TRANSACTIONS)) {
            ends = reader.ends();
            PaymentReader payments = new PaymentReader(registry, ends.size());
            waitForTheEngine(ends);
            reader.to(ends, message -> {
                try {
                    sent.add(payments.read(
                                    message.key(),
                                    message.value(),
                                    message.partition(),
                                    Instant.ofEpochMilli(message.timestamp()))
                            .id());
                } catch (Refused e) {
                    refused[0]++;
                }
            });
        }

        Map<String, Integer> decided = new HashMap<>();
        Map<String, Integer> outcomes = new TreeMap<>();
        Deserializer<Decision> decisions = Schemas.deserializer(registry);
        try (Reader reader = new Reader(Topics.DECISIONS)) {
            reader.toTheEnd(message -> {
                Decision decision = decisions.deserialize(message.topic(), message.value());
                decided.merge(decision.getTransaction().getId(), 1, Integer::sum);
                outcomes.merge(decision.getOutcome().name(), 1, Integer::sum);
            });
        }

        Map<String, Integer> letters = new TreeMap<>();
        try (Reader reader = new Reader(Topics.DEAD_LETTERS)) {
            reader.toTheEnd(message -> {
                // Payments go on arriving, so there can be letters about newer ones.
                String origin = header(message, "sievepoint.origin");
                int at = origin.lastIndexOf('@');
                int dash = origin.lastIndexOf('-', at);
                TopicPartition from =
                        new TopicPartition(origin.substring(0, dash), Integer.parseInt(origin.substring(dash + 1, at)));
                if (Long.parseLong(origin.substring(at + 1)) < ends.get(from)) {
                    letters.merge(header(message, "sievepoint.reason"), 1, Integer::sum);
                }
            });
        }

        long missing = sent.stream().filter(id -> !decided.containsKey(id)).count();
        long repeated = decided.values().stream().filter(count -> count > 1).count();
        // The engine only finds out about a conflict because it knows the other payment.
        long expected = letters.entrySet().stream()
                .filter(reason -> !reason.getKey().equals("CONFLICT"))
                .mapToLong(Map.Entry::getValue)
                .sum();
        System.out.printf(
                "payments %d, missing %d, decided more than once %d, outcomes %s%nrefused records %d, dead letters %s%n",
                sent.size(), missing, repeated, outcomes, refused[0], letters);
        return !sent.isEmpty() && missing == 0 && repeated == 0 && refused[0] == expected;
    }

    private static String header(ConsumerRecord<byte[], byte[]> message, String name) {
        return new String(message.headers().lastHeader(name).value(), UTF_8);
    }

    /** The engine commits where it is together with what it decided, so afterwards every decision is there. */
    private void waitForTheEngine(Map<TopicPartition, Long> ends) throws InterruptedException {
        Instant patience = Instant.now().plus(PATIENCE);
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, settings.kafka()))) {
            while (!reached(admin, ends)) {
                if (Instant.now().isAfter(patience)) {
                    throw new IllegalStateException("the engine did not come to the end of the payments");
                }
                Thread.sleep(500);
            }
        }
    }

    private static boolean reached(Admin admin, Map<TopicPartition, Long> ends) throws InterruptedException {
        try {
            Map<TopicPartition, OffsetAndMetadata> done = admin.listConsumerGroupOffsets(Topics.ENGINE_GROUP)
                    .partitionsToOffsetAndMetadata()
                    .get();
            return ends.entrySet().stream().allMatch(end -> {
                OffsetAndMetadata offset = done.get(end.getKey());
                return end.getValue() == 0 || (offset != null && offset.offset() >= end.getValue());
            });
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    private final class Reader implements AutoCloseable {

        private final KafkaConsumer<byte[], byte[]> consumer;
        private final List<TopicPartition> partitions;

        Reader(String topic) {
            consumer = new KafkaConsumer<>(
                    Map.of(
                            ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                            settings.kafka(),
                            // What a transaction wrote that did not end was never decided.
                            ConsumerConfig.ISOLATION_LEVEL_CONFIG,
                            "read_committed",
                            ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                            false),
                    new ByteArrayDeserializer(),
                    new ByteArrayDeserializer());
            partitions = consumer.partitionsFor(topic).stream()
                    .map(partition -> new TopicPartition(topic, partition.partition()))
                    .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
        }

        Map<TopicPartition, Long> ends() {
            return consumer.endOffsets(partitions);
        }

        void toTheEnd(Consumer<ConsumerRecord<byte[], byte[]>> action) {
            to(ends(), action);
        }

        void to(Map<TopicPartition, Long> ends, Consumer<ConsumerRecord<byte[], byte[]>> action) {
            do {
                consumer.poll(Duration.ofMillis(200)).forEach(message -> {
                    // Payments go on arriving while we look.
                    if (message.offset() < ends.get(new TopicPartition(message.topic(), message.partition()))) {
                        action.accept(message);
                    }
                });
            } while (ends.entrySet().stream().anyMatch(end -> consumer.position(end.getKey()) < end.getValue()));
        }

        @Override
        public void close() {
            consumer.close();
        }
    }
}
