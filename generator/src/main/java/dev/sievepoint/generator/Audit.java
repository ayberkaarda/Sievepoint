package dev.sievepoint.generator;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.domain.Payment;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.PaymentReader;
import dev.sievepoint.schemas.PaymentReader.Refused;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.Deserializer;

/** Compares what went into the engine with what came out, without trusting anything that the engine says. */
final class Audit {

    /** What the engine calls a payment with the customer, the ID and the time of another one. */
    static final String CONFLICT = "CONFLICT";

    private static final Duration PATIENCE = Duration.ofMinutes(3);

    private final Settings settings;
    private final SchemaRegistryClient registry;

    private Audit(Settings settings, SchemaRegistryClient registry) {
        this.settings = settings;
        this.registry = registry;
    }

    /** Returns whether every payment has exactly one decision and everything else exactly one dead letter. */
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

    /**
     * New payments may arrive all the time. The ends are taken in this order: of the payments that must be decided, of
     * the answers, and of the payments again. So whatever an answer is about has been read, and an answer about nothing
     * is a mistake.
     */
    private boolean run() throws InterruptedException {
        Comparison comparison = new Comparison();
        Map<String, Integer> outcomes = new TreeMap<>();
        try (Reader payments = new Reader(Topics.TRANSACTIONS);
                Reader decisions = new Reader(Topics.DECISIONS);
                Reader letters = new Reader(Topics.DEAD_LETTERS)) {
            Map<TopicPartition, Long> required = payments.ends();
            waitForTheEngine(required);
            Map<TopicPartition, Long> decided = decisions.committedEnds();
            Map<TopicPartition, Long> refused = letters.committedEnds();

            PaymentReader reader = new PaymentReader(registry, required.size());
            payments.to(payments.ends(), message -> compare(comparison, reader, required, message));
            Deserializer<Decision> deserializer = Schemas.deserializer(registry);
            decisions.to(decided, message -> {
                Decision decision = deserializer.deserialize(message.topic(), message.value());
                comparison.decision(Wire.fromWire(decision.getTransaction()));
                outcomes.merge(decision.getOutcome().name(), 1, Integer::sum);
            });
            letters.to(
                    refused,
                    message -> comparison.letter(
                            header(message, "sievepoint.origin"),
                            header(message, "sievepoint.reason"),
                            message.key(),
                            message.value()));
        }
        Comparison.Result result = comparison.result();
        System.out.printf(
                "payments %d, missing %d, decided more than once %d, unexpected %d, outcomes %s%n",
                result.payments(), result.missing(), result.repeated(), result.unexpected(), outcomes);
        System.out.printf(
                "refused records %d, dead letters %s, missing %d, more than one %d, wrong %d, unexpected %d%n",
                result.refused(),
                result.letters(),
                result.missingLetters(),
                result.repeatedLetters(),
                result.wrongLetters(),
                result.unexpectedLetters());
        result.examples().forEach(System.out::println);
        return result.isRight();
    }

    private static void compare(
            Comparison comparison,
            PaymentReader reader,
            Map<TopicPartition, Long> required,
            ConsumerRecord<byte[], byte[]> message) {
        TopicPartition partition = new TopicPartition(message.topic(), message.partition());
        String origin = "%s@%d".formatted(partition, message.offset());
        boolean must = message.offset() < required.get(partition);
        Payment payment;
        try {
            payment = reader.read(
                    message.key(), message.value(), message.partition(), Instant.ofEpochMilli(message.timestamp()));
        } catch (Refused e) {
            comparison.refused(e.reason().name(), origin, message.key(), message.value(), must);
            return;
        }
        comparison.payment(payment, origin, message.key(), message.value(), must);
    }

    /** The engine adds its own behind the ones of the sender. */
    private static String header(ConsumerRecord<byte[], byte[]> message, String name) {
        Header header = message.headers().lastHeader(name);
        return header == null ? "nothing" : new String(header.value(), UTF_8);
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

        /**
         * The ends without open transactions, but not before anything that was written up to now. The place of the
         * engine can be readable a moment earlier than the decisions of the same transaction.
         */
        Map<TopicPartition, Long> committedEnds() throws InterruptedException {
            Map<TopicPartition, Long> written = new HashMap<>();
            try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, settings.kafka()))) {
                var ends = admin.listOffsets(
                        partitions.stream().collect(Collectors.toMap(Function.identity(), _ -> OffsetSpec.latest())));
                for (TopicPartition partition : partitions) {
                    written.put(partition, ends.partitionResult(partition).get().offset());
                }
            } catch (ExecutionException e) {
                throw new IllegalStateException(e.getCause());
            }
            Instant patience = Instant.now().plus(PATIENCE);
            while (true) {
                Map<TopicPartition, Long> committed = ends();
                if (written.entrySet().stream().allMatch(end -> committed.get(end.getKey()) >= end.getValue())) {
                    return committed;
                }
                if (Instant.now().isAfter(patience)) {
                    throw new IllegalStateException("a transaction of the engine does not end");
                }
                Thread.sleep(100);
            }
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
