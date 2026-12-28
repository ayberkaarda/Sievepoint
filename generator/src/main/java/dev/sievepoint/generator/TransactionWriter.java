package dev.sievepoint.generator;

import dev.sievepoint.domain.Payment;
import dev.sievepoint.schemas.FraudLabel;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Transaction;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringSerializer;

/** Sends payments to the engine. */
final class TransactionWriter implements AutoCloseable {

    private final SchemaRegistryClient registry;
    private final Serializer<Transaction> serializer;
    private final Serializer<FraudLabel> labels;
    private final KafkaProducer<String, byte[]> producer;
    private final AtomicReference<Exception> failure = new AtomicReference<>();

    TransactionWriter(Settings settings) {
        registry = Schemas.client(settings.registry());
        serializer = Schemas.serializer(registry);
        labels = Schemas.serializer(registry);
        producer = new KafkaProducer<>(
                Map.of(
                        ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        settings.kafka(),
                        ProducerConfig.LINGER_MS_CONFIG,
                        5,
                        ProducerConfig.COMPRESSION_TYPE_CONFIG,
                        "lz4"),
                new StringSerializer(),
                new ByteArraySerializer());
    }

    void send(Arrival arrival) {
        Payment payment = arrival.labelled().payment();
        byte[] value = serializer.serialize(Topics.TRANSACTIONS, Wire.toWire(payment));
        if (arrival.broken()) {
            value = Arrays.copyOf(value, value.length / 2);
        }
        // The label first: a label without a payment does no harm, and fraud without a label would count as honest.
        arrival.labelled()
                .fraud()
                .map(pattern -> new FraudLabel(payment.id(), pattern.name()))
                .ifPresent(label -> send(Topics.LABELS, payment.id(), labels.serialize(Topics.LABELS, label)));
        send(Topics.TRANSACTIONS, payment.customer(), value);
    }

    private void send(String topic, String key, byte[] value) {
        var _ = producer.send(new ProducerRecord<>(topic, key, value), (_, problem) -> {
            if (problem != null) {
                failure.compareAndSet(null, problem);
            }
        });
    }

    /** Waits until Kafka has everything. */
    void flush() {
        producer.flush();
        Exception problem = failure.get();
        if (problem != null) {
            throw new IllegalStateException("Kafka did not take a payment", problem);
        }
    }

    @Override
    public void close() throws IOException {
        producer.close();
        serializer.close();
        labels.close();
        registry.close();
    }
}
