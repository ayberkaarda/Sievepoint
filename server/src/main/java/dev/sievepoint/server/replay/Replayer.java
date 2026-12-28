package dev.sievepoint.server.replay;

import dev.sievepoint.domain.Rule;
import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.PaymentReader;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.server.replay.PartitionReplay.Made;
import dev.sievepoint.server.replay.PartitionReplay.Question;
import dev.sievepoint.server.rules.RuleBook;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.Deserializer;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Reads the topics from their beginning and decides again, with the history on the heap. It has no consumer group,
 * writes to no topic and does not see the state of the engine, so a replay cannot disturb anybody.
 */
@Component
class Replayer {

    private static final Duration PATIENCE = Duration.ofSeconds(30);

    private final String kafka;
    private final String transactions;
    private final String decisions;
    private final String group;
    private final int threads;
    private final SchemaRegistryClient registry;
    private final RuleBook rules;

    Replayer(
            @Value("${spring.kafka.bootstrap-servers}") String kafka,
            @Value("${sievepoint.replay.transactions}") String transactions,
            @Value("${sievepoint.replay.decisions}") String decisions,
            @Value("${sievepoint.replay.engine}") String group,
            @Value("${sievepoint.replay.threads}") int threads,
            SchemaRegistryClient registry,
            RuleBook rules) {
        this.kafka = kafka;
        this.transactions = transactions;
        this.decisions = decisions;
        this.group = group;
        this.threads = threads;
        this.registry = registry;
        this.rules = rules;
    }

    /** The end of a partition when the replay began. What comes later is for another one. */
    private record Range(TopicPartition partition, long begin, long end) {}

    /**
     * Decides again about everything that was decided so far.
     *
     * @param fraud the IDs of payments that turned out to be fraud
     * @param progress gets the number of payments now and then, from several threads
     */
    ReplayReport replay(
            @Nullable Rule candidate,
            @Nullable Instant from,
            @Nullable Instant until,
            Set<String> fraud,
            LongConsumer progress)
            throws InterruptedException {
        Question question = new Question(candidate, from, until);
        // The engine commits how far it is together with its decisions, so up to there every payment has one. It goes
        // on
        // meanwhile. What was decided before the first question is about payments up to there, and all decisions about
        // those are there at the time of the last question. In between there can be some about newer payments.
        List<Range> before = ranges(decisions, false);
        List<Range> sent = ranges(transactions, true);
        List<Range> made = ranges(decisions, false);
        boolean complete = made.stream().allMatch(range -> range.begin() == 0)
                && sent.stream().allMatch(range -> range.begin() == 0);
        Map<Long, Ruleset> known = new ConcurrentHashMap<>();
        AtomicLong done = new AtomicLong();

        List<PartitionReplay> partitions = new ArrayList<>();
        List<Future<?>> running = new ArrayList<>();
        try (ExecutorService workers = Executors.newFixedThreadPool(threads)) {
            for (int number = 0; number < sent.size(); number++) {
                Range payments = sent.get(number);
                Range answers = made.get(number);
                long settled = before.get(number).end();
                boolean whole = payments.begin() == 0 && answers.begin() == 0;
                PartitionReplay partition = new PartitionReplay(
                        question,
                        revision -> known.computeIfAbsent(revision, this::ruleset),
                        fraud::contains,
                        new PaymentReader(registry, sent.size()));
                partitions.add(partition);
                running.add(workers.submit(() -> {
                    Deserializer<Decision> deserializer = Schemas.deserializer(registry);
                    try (Records in = new Records(payments);
                            Records out = new Records(answers)) {
                        partition.run(in, new Decisions(out, deserializer, settled), whole, () -> {
                            long count = done.incrementAndGet();
                            if (count % 1_000 == 0) {
                                progress.accept(count);
                            }
                        });
                    }
                }));
            }
            for (Future<?> one : running) {
                try {
                    one.get();
                } catch (ExecutionException e) {
                    workers.shutdownNow();
                    throw e.getCause() instanceof RuntimeException problem
                            ? problem
                            : new IllegalStateException(e.getCause());
                }
            }
        }
        return PartitionReplay.report(partitions, complete, candidate != null);
    }

    private Ruleset ruleset(long revision) {
        return rules.revision(revision)
                .orElseThrow(() -> new IllegalStateException("Nobody knows revision %d".formatted(revision)));
    }

    private List<Range> ranges(String topic, boolean done) {
        try (KafkaConsumer<byte[], byte[]> consumer = consumer()) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                    .map(info -> new TopicPartition(topic, info.partition()))
                    .sorted(Comparator.comparingInt(TopicPartition::partition))
                    .toList();
            Map<TopicPartition, Long> begins = consumer.beginningOffsets(partitions);
            Map<TopicPartition, Long> ends = new HashMap<>();
            if (done) {
                consumer.committed(Set.copyOf(partitions)).forEach((partition, committed) -> {
                    if (committed != null) {
                        ends.put(partition, committed.offset());
                    }
                });
            } else {
                ends.putAll(consumer.endOffsets(partitions));
            }
            return partitions.stream()
                    .map(partition -> new Range(partition, begins.get(partition), ends.getOrDefault(partition, 0L)))
                    .toList();
        }
    }

    private KafkaConsumer<byte[], byte[]> consumer() {
        return new KafkaConsumer<>(
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        kafka,
                        // Only to ask how far the engine is. It never joins the group and commits nothing.
                        ConsumerConfig.GROUP_ID_CONFIG,
                        group,
                        ConsumerConfig.ISOLATION_LEVEL_CONFIG,
                        "read_committed",
                        ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                        false,
                        ConsumerConfig.MAX_POLL_RECORDS_CONFIG,
                        2_000),
                new ByteArrayDeserializer(),
                new ByteArrayDeserializer());
    }

    /** The records of a partition one after the other. */
    private final class Records implements Iterator<ConsumerRecord<byte[], byte[]>>, AutoCloseable {

        private final KafkaConsumer<byte[], byte[]> consumer = consumer();
        private final Range range;
        private Iterator<ConsumerRecord<byte[], byte[]>> batch = Collections.emptyIterator();

        Records(Range range) {
            this.range = range;
            consumer.assign(List.of(range.partition()));
            consumer.seek(range.partition(), range.begin());
        }

        /** Transactions leave marks in a topic that are no records, so only the position says where the end is. */
        @Override
        public boolean hasNext() {
            Instant patience = Instant.now().plus(PATIENCE);
            while (!batch.hasNext()) {
                if (consumer.position(range.partition()) >= range.end()) {
                    return false;
                }
                if (Instant.now().isAfter(patience)) {
                    throw new IllegalStateException("Kafka sent nothing for " + PATIENCE);
                }
                // A poll can bring more than was there when the replay began.
                batch = consumer.poll(Duration.ofMillis(500)).records(range.partition()).stream()
                        .filter(message -> message.offset() < range.end())
                        .iterator();
            }
            return true;
        }

        @Override
        public ConsumerRecord<byte[], byte[]> next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            return batch.next();
        }

        @Override
        public void close() {
            consumer.close();
        }
    }

    /** @param settled where the decisions ended before the replay asked how far the engine is */
    private record Decisions(Records records, Deserializer<Decision> deserializer, long settled)
            implements Iterator<Made> {

        @Override
        public boolean hasNext() {
            return records.hasNext();
        }

        @Override
        public Made next() {
            ConsumerRecord<byte[], byte[]> message = records.next();
            return new Made(deserializer.deserialize(message.topic(), message.value()), message.offset() < settled);
        }
    }
}
