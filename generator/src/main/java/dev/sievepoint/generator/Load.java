package dev.sievepoint.generator;

import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.LongStream;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.Deserializer;

/**
 * Sends payments at a fixed rate and measures how long each one waits for its decision, as a bank that asks would see
 * it: from the moment at which it should have been sent until a reader of committed records has the answer. A payment
 * that is sent late because something is slow counts from its own moment, so slowness cannot hide itself.
 */
final class Load {

    /** This program is slow at first as well. */
    private static final Duration WARM_UP = Duration.ofSeconds(8);

    private static final Duration PATIENCE = Duration.ofMinutes(2);
    /** Far in the past, so that no payment is from the future however fast they are sent. */
    private static final Duration LONG_AGO = Duration.ofDays(60);

    private record Pending(int second, long due) {}

    private final Settings settings;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final Set<String> sent = new HashSet<>();

    private Load(Settings settings) {
        this.settings = settings;
    }

    /**
     * Writes a line for each second to the output and a summary of each rate to the errors. The line has the payments
     * that should have been sent in that second and got an answer, so one without an answer is only in the summary.
     *
     * @return whether every payment got an answer
     * @throws IllegalStateException if not everything was sent
     */
    static boolean run(Settings settings) throws IOException, InterruptedException {
        return new Load(settings).run();
    }

    private boolean run() throws IOException, InterruptedException {
        Simulation simulation = new Simulation(new Scenario(
                settings.seed(),
                settings.customers(),
                settings.paymentsPerDay(),
                settings.fraudShare(),
                true,
                Instant.now().minus(LONG_AGO)));
        try (TransactionWriter writer = new TransactionWriter(settings);
                SchemaRegistryClient registry = Schemas.client(settings.registry());
                KafkaConsumer<byte[], byte[]> consumer = consumer()) {
            // The customers need a past, or the rules would have nothing to look at.
            Instant until = Instant.now().minus(LONG_AGO).plus(settings.history());
            long began = System.nanoTime();
            long before = 0;
            Arrival arrival = simulation.next();
            for (; arrival.at().isBefore(until); arrival = simulation.next()) {
                writer.send(arrival);
                sent.add(arrival.labelled().payment().id());
                before++;
            }
            writer.flush();
            Audit.waitForTheEngine(settings);
            System.err.printf(
                    "%d payments of the past were decided in %.0f s%n", before, (System.nanoTime() - began) / 1e9);

            Deserializer<Decision> decisions = Schemas.deserializer(registry);
            boolean all = step(settings.rates().getFirst(), WARM_UP, simulation, writer, consumer, decisions, false);
            System.out.println("rate,second,answered,p50_ms,p99_ms,max_ms");
            for (int rate : settings.rates()) {
                all &= step(rate, settings.duration(), simulation, writer, consumer, decisions, true);
            }
            return all;
        }
    }

    private boolean step(
            int rate,
            Duration duration,
            Simulation simulation,
            TransactionWriter writer,
            KafkaConsumer<byte[], byte[]> consumer,
            Deserializer<Decision> decisions,
            boolean reported)
            throws InterruptedException {
        // Making payments takes time as well, so it happens before.
        List<Arrival> payments = new ArrayList<>();
        for (long left = rate * duration.toSeconds(); left > 0; left--) {
            payments.add(simulation.next());
        }
        consumer.seekToEnd(consumer.assignment());
        consumer.assignment().forEach(consumer::position);
        long start = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200);
        FutureTask<Void> sender = new FutureTask<>(() -> send(rate, payments, writer, start), null);
        // If it hangs it must not keep the program alive.
        Thread.ofPlatform().daemon().start(sender);

        List<List<Long>> waits = new ArrayList<>();
        for (int second = 0; second <= payments.size() / rate; second++) {
            waits.add(new ArrayList<>());
        }
        long last = start;
        Instant patience = Instant.now().plus(duration).plus(PATIENCE);
        while (!(sender.isDone() && (pending.isEmpty() || sender.state() == Future.State.FAILED))
                && Instant.now().isBefore(patience)) {
            for (ConsumerRecord<byte[], byte[]> message : consumer.poll(Duration.ofMillis(50))) {
                Decision decision = decisions.deserialize(message.topic(), message.value());
                long now = System.nanoTime();
                Pending payment = pending.remove(decision.getTransaction().getId());
                if (payment != null) {
                    waits.get(payment.second()).add(now - payment.due());
                    last = now;
                }
            }
        }
        requireSent(sender, PATIENCE);
        int unanswered = pending.size();
        pending.clear();
        if (reported) {
            report(rate, waits, unanswered, (last - start) / 1e9);
        }
        return unanswered == 0;
    }

    private void send(int rate, List<Arrival> payments, TransactionWriter writer, long start) {
        for (int number = 0; number < payments.size(); number++) {
            long due = start + (long) (number * 1e9 / rate);
            for (long left = due - System.nanoTime(); left > 0; left = due - System.nanoTime()) {
                LockSupport.parkNanos(left);
            }
            Arrival arrival = payments.get(number);
            // A broken record gets no decision, and a repeated one no second one.
            String id = arrival.labelled().payment().id();
            if (!arrival.broken() && sent.add(id)) {
                pending.put(id, new Pending(number / rate, due));
            }
            writer.send(arrival);
        }
        writer.flush();
    }

    /** Labels and broken records get no answer, so only the sender can say that one of them is missing. */
    static void requireSent(Future<?> sender, Duration patience) throws InterruptedException {
        try {
            sender.get(patience.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new IllegalStateException("not everything was sent", e.getCause());
        } catch (TimeoutException e) {
            throw new IllegalStateException("sending did not end", e);
        }
    }

    private static void report(int rate, List<List<Long>> waits, int unanswered, double seconds) {
        for (int second = 0; second < waits.size(); second++) {
            long[] sorted = sorted(waits.get(second).stream().mapToLong(Long::longValue));
            if (sorted.length > 0) {
                System.out.printf(
                        "%d,%d,%d,%.1f,%.1f,%.1f%n",
                        rate, second, sorted.length, at(sorted, 0.5), at(sorted, 0.99), at(sorted, 1));
            }
        }
        long[] all = sorted(waits.stream().flatMapToLong(some -> some.stream().mapToLong(Long::longValue)));
        System.err.printf(
                "%d per second: %d decisions, %d unanswered, %.0f decided per second, "
                        + "p50 %.0f ms, p95 %.0f ms, p99 %.0f ms, longest %.0f ms%n",
                rate,
                all.length,
                unanswered,
                all.length / seconds,
                at(all, 0.5),
                at(all, 0.95),
                at(all, 0.99),
                at(all, 1));
    }

    private static long[] sorted(LongStream values) {
        long[] sorted = values.toArray();
        Arrays.sort(sorted);
        return sorted;
    }

    /** The smallest value that is not less than this share of all, in milliseconds. */
    static double at(long[] sorted, double share) {
        return sorted.length == 0 ? Double.NaN : sorted[(int) Math.ceil(share * sorted.length) - 1] / 1e6;
    }

    private KafkaConsumer<byte[], byte[]> consumer() {
        KafkaConsumer<byte[], byte[]> consumer = new KafkaConsumer<>(
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        settings.kafka(),
                        ConsumerConfig.ISOLATION_LEVEL_CONFIG,
                        "read_committed",
                        ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                        false,
                        ConsumerConfig.MAX_POLL_RECORDS_CONFIG,
                        5_000),
                new ByteArrayDeserializer(),
                new ByteArrayDeserializer());
        consumer.assign(consumer.partitionsFor(Topics.DECISIONS).stream()
                .map(info -> new TopicPartition(Topics.DECISIONS, info.partition()))
                .toList());
        return consumer;
    }
}
