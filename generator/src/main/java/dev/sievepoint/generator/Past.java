package dev.sievepoint.generator;

import dev.sievepoint.domain.Payment;
import dev.sievepoint.schemas.PaymentReader;
import dev.sievepoint.schemas.PaymentReader.Refused;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.utils.Utils;

/**
 * What earlier runs of the generator left in the topic of payments.
 *
 * <p>A series is the same each time it is made, and every partition gets its part of it in order. So each partition has
 * the beginning of its part, and how many records there are says where to go on. This is also true if the generator was
 * killed while it was sending.
 *
 * @param sent how many records each partition ever got, including deleted ones
 * @param last the last record of each partition that has one, or nothing if it is broken
 */
record Past(List<Long> sent, Map<Integer, Optional<Payment>> last) {

    static Past read(Settings settings) throws IOException {
        try (SchemaRegistryClient registry = Schemas.client(settings.registry());
                KafkaConsumer<byte[], byte[]> consumer = new KafkaConsumer<>(
                        Map.of(
                                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                settings.kafka(),
                                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                                false),
                        new ByteArrayDeserializer(),
                        new ByteArrayDeserializer())) {
            List<TopicPartition> partitions = new ArrayList<>();
            int count = consumer.partitionsFor(Topics.TRANSACTIONS).size();
            for (int partition = 0; partition < count; partition++) {
                partitions.add(new TopicPartition(Topics.TRANSACTIONS, partition));
            }
            Map<TopicPartition, Long> begins = consumer.beginningOffsets(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            List<TopicPartition> filled = partitions.stream()
                    .filter(partition -> begins.get(partition) < ends.get(partition))
                    .toList();
            consumer.assign(filled);
            filled.forEach(partition -> consumer.seek(partition, ends.get(partition) - 1));

            PaymentReader payments = new PaymentReader(registry, count);
            Map<Integer, Optional<Payment>> last = new HashMap<>();
            while (last.size() < filled.size()) {
                for (ConsumerRecord<byte[], byte[]> message : consumer.poll(Duration.ofMillis(200))) {
                    last.putIfAbsent(message.partition(), payment(payments, message));
                }
            }
            return new Past(partitions.stream().map(ends::get).toList(), last);
        }
    }

    private static Optional<Payment> payment(PaymentReader payments, ConsumerRecord<byte[], byte[]> message) {
        try {
            return Optional.of(payments.read(
                    message.key(), message.value(), message.partition(), Instant.ofEpochMilli(message.timestamp())));
        } catch (Refused e) {
            return Optional.empty();
        }
    }

    boolean isEmpty() {
        return last.isEmpty();
    }

    /** The scenario that made these records, or nothing if it was another one or somebody else sent some of them. */
    Optional<Scenario> continues(Scenario wanted, Instant now) {
        Set<Optional<Instant>> starts = last.values().stream()
                .flatMap(Optional::stream)
                .map(payment -> Customers.start(payment.id()))
                .collect(Collectors.toSet());
        if (starts.size() != 1) {
            return Optional.empty();
        }
        return starts.iterator()
                .next()
                .filter(start -> start.isBefore(now))
                .map(wanted::startingAt)
                .filter(scenario -> made(scenario, now));
    }

    /** Whether the last record of each partition is where the series has it. */
    private boolean made(Scenario scenario, Instant now) {
        Skip skip = new Skip();
        Set<Integer> open = last.keySet().stream().collect(Collectors.toSet());
        Simulation simulation = new Simulation(scenario);
        for (Arrival arrival = simulation.next();
                !open.isEmpty() && arrival.at().isBefore(now);
                arrival = simulation.next()) {
            int partition = partition(arrival);
            if (skip.isThere(arrival) && skip.left[partition] == 0 && open.remove(partition)) {
                Payment payment = arrival.labelled().payment();
                if (!last.get(partition).equals(arrival.broken() ? Optional.empty() : Optional.of(payment))) {
                    return false;
                }
            }
        }
        return open.isEmpty();
    }

    private int partition(Arrival arrival) {
        byte[] key = Utils.utf8(arrival.labelled().payment().customer());
        return Utils.toPositive(Utils.murmur2(key)) % sent.size();
    }

    /** Goes through the series from its beginning and says what is in the topic already. */
    final class Skip {

        private final long[] left = sent.stream().mapToLong(Long::longValue).toArray();

        boolean isThere(Arrival arrival) {
            int partition = partition(arrival);
            if (left[partition] == 0) {
                return false;
            }
            left[partition]--;
            return true;
        }
    }
}
