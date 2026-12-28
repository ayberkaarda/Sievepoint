package dev.sievepoint.engine;

import static dev.sievepoint.engine.Transactions.NOON;
import static dev.sievepoint.engine.Transactions.payment;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.sievepoint.domain.Payment;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.PaymentReader;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Transaction;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.avro.AvroSchema;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import io.confluent.kafka.schemaregistry.client.rest.exceptions.RestClientException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The whole program against a real broker and a real schema registry. */
// The other test runs an engine of its own on the same topics, so this one has to be gone by then.
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EngineTest {

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry properties) {
        properties.add("sievepoint.kafka", Infrastructure::kafka);
        properties.add("sievepoint.registry", Infrastructure::registry);
        properties.add("sievepoint.state-directory", () -> "build/state/" + UUID.randomUUID());
    }

    @Test
    void decidesAboutEachPaymentOnceInTheOrderOfTheCustomer() throws Exception {
        List<Payment> payments = IntStream.range(0, 200)
                .mapToObj(number -> payment("TXN-%03d".formatted(number), "CUS-" + number % 20, 1 + number))
                .toList();
        try (SchemaRegistryClient registry = Schemas.client(Infrastructure.registry());
                KafkaProducer<String, byte[]> producer = new KafkaProducer<>(
                        Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.kafka()),
                        new StringSerializer(),
                        new ByteArraySerializer());
                KafkaConsumer<String, Decision> consumer = consumer(registry)) {
            consumer.subscribe(List.of(Topics.DECISIONS));
            var _ = producer.send(new ProducerRecord<>(Topics.TRANSACTIONS, "CUS-0", new byte[] {1, 2, 3}));
            for (Payment payment : payments) {
                byte[] value =
                        Schemas.<Transaction>serializer(registry).serialize(Topics.TRANSACTIONS, Wire.toWire(payment));
                var _ = producer.send(new ProducerRecord<>(Topics.TRANSACTIONS, payment.customer(), value));
            }
            producer.flush();

            List<Decision> decisions = new ArrayList<>();
            await().atMost(Duration.ofMinutes(1)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(message -> add(decisions, message.value()));
                return decisions.size() >= payments.size();
            });
            consumer.poll(Duration.ofSeconds(1)).forEach(message -> add(decisions, message.value()));

            assertThat(decisions).hasSize(payments.size());
            assertThat(ids(decisions, "CUS-7")).isSorted().hasSize(10);
            assertThat(decisions.stream()
                            .collect(toMap(decision -> decision.getTransaction().getId(), Decision::getRevision)))
                    .hasSize(payments.size())
                    .allSatisfy((id, revision) -> assertThat(revision).isEqualTo(1));
        }
    }

    private static void add(List<Decision> decisions, Decision decision) {
        if (decision.getTransaction().getCustomerId().length() < 7) {
            decisions.add(decision);
        }
    }

    private static List<String> ids(List<Decision> decisions, String customer) {
        return decisions.stream()
                .map(Decision::getTransaction)
                .filter(transaction -> transaction.getCustomerId().equals(customer))
                .map(Transaction::getId)
                .toList();
    }

    private static KafkaConsumer<String, Decision> consumer(SchemaRegistryClient registry) {
        return new KafkaConsumer<>(
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        Infrastructure.kafka(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        UUID.randomUUID().toString(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.ISOLATION_LEVEL_CONFIG,
                        "read_committed"),
                new StringDeserializer(),
                Schemas.deserializer(registry));
    }

    @Test
    void theRegistryRefusesASchemaThatOldProgramsCannotRead() throws Exception {
        try (SchemaRegistryClient registry = Schemas.client(Infrastructure.registry())) {
            String broken = Transaction.getClassSchema().toString().replace("\"amountCents\"", "\"amount\"");
            assertThatThrownBy(() -> registry.register(Topics.TRANSACTIONS + "-value", new AvroSchema(broken)))
                    .isInstanceOfSatisfying(
                            RestClientException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(409));
        }
    }

    @Test
    void aBrokenRecordOfAnySizeIsPutAside() throws Exception {
        byte[] large = new byte[1024 * 1024 - 200];
        new Random(1).nextBytes(large);
        try (KafkaProducer<String, byte[]> producer = new KafkaProducer<>(
                        Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.kafka()),
                        new StringSerializer(),
                        new ByteArraySerializer());
                KafkaConsumer<byte[], byte[]> consumer = new KafkaConsumer<>(
                        Map.of(
                                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                Infrastructure.kafka(),
                                ConsumerConfig.ISOLATION_LEVEL_CONFIG,
                                "read_committed"),
                        new ByteArrayDeserializer(),
                        new ByteArrayDeserializer())) {
            TopicPartition letters = new TopicPartition(Topics.DEAD_LETTERS, 0);
            consumer.assign(List.of(letters));
            consumer.seekToBeginning(List.of(letters));
            RecordMetadata sent = producer.send(new ProducerRecord<>(Topics.TRANSACTIONS, "CUS-0", large))
                    .get();
            await().atMost(Duration.ofMinutes(1)).until(() -> {
                boolean found = false;
                for (var letter : consumer.poll(Duration.ofMillis(200))) {
                    if (Arrays.equals(letter.value(), large)) {
                        found = true;
                        assertThat(new String(letter.key(), UTF_8)).isEqualTo("CUS-0");
                        assertThat(header(letter.headers(), DeadLetters.REASON)).isEqualTo("MALFORMED");
                        assertThat(header(letter.headers(), DeadLetters.ORIGIN))
                                .isEqualTo("transactions-%d@%d".formatted(sent.partition(), sent.offset()));
                    }
                }
                return found;
            });
        }
    }

    private static String header(Headers headers, String name) {
        return new String(headers.lastHeader(name).value(), UTF_8);
    }

    /** A decision has the headers of the payment and is larger, so the largest payment needs more room on its way out. */
    @Test
    void theLargestPaymentIsDecidedAndTheNextOneAsWell() throws Exception {
        try (SchemaRegistryClient registry = Schemas.client(Infrastructure.registry());
                KafkaProducer<String, byte[]> producer = new KafkaProducer<>(
                        Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.kafka()),
                        new StringSerializer(),
                        new ByteArraySerializer());
                KafkaConsumer<String, Decision> consumer = consumer(registry)) {
            consumer.subscribe(List.of(Topics.DECISIONS));
            byte[] noise = new byte[1024 * 1024 - 400];
            new Random(2).nextBytes(noise);
            for (String id : List.of("TXN-LARGE", "TXN-NEXT")) {
                byte[] value = Schemas.<Transaction>serializer(registry)
                        .serialize(Topics.TRANSACTIONS, Wire.toWire(payment(id, "CUS-LARGE", 1)));
                ProducerRecord<String, byte[]> message = new ProducerRecord<>(Topics.TRANSACTIONS, "CUS-LARGE", value);
                if (id.equals("TXN-LARGE")) {
                    message.headers().add("noise", noise);
                }
                producer.send(message).get();
            }
            List<Decision> decisions = new ArrayList<>();
            await().atMost(Duration.ofMinutes(1)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(message -> decisions.add(message.value()));
                return ids(decisions, "CUS-LARGE").equals(List.of("TXN-LARGE", "TXN-NEXT"));
            });
        }
    }

    @Test
    void aSenderThatDividesCustomersInAnotherWayIsNoticed() throws Exception {
        Payment payment = payment("TXN-W", "CUS-W", 1);
        try (SchemaRegistryClient registry = Schemas.client(Infrastructure.registry())) {
            byte[] value =
                    Schemas.<Transaction>serializer(registry).serialize(Topics.TRANSACTIONS, Wire.toWire(payment));
            byte[] key = payment.customer().getBytes(UTF_8);
            PaymentReader reader = new PaymentReader(registry, Setup.PARTITIONS);
            List<Integer> accepted = new ArrayList<>();
            for (int partition = 0; partition < Setup.PARTITIONS; partition++) {
                try {
                    reader.read(key, value, partition, NOON);
                    accepted.add(partition);
                } catch (PaymentReader.Refused e) {
                    assertThat(e.reason()).isEqualTo(PaymentReader.Reason.WRONG_PARTITION);
                }
            }
            // The one that the ordinary client chooses.
            try (KafkaProducer<String, byte[]> producer = new KafkaProducer<>(
                    Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, Infrastructure.kafka()),
                    new StringSerializer(),
                    new ByteArraySerializer())) {
                assertThat(accepted)
                        .containsExactly(
                                producer.send(new ProducerRecord<>(Topics.TRANSACTIONS, payment.customer(), value))
                                        .get()
                                        .partition());
            }
        }
    }

    @Test
    void aTopicThatDoesNotFitIsNotAccepted() throws Exception {
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", Infrastructure.kafka()))) {
            for (ConfigEntry wrong : List.of(
                    new ConfigEntry("message.timestamp.type", "CreateTime"),
                    new ConfigEntry("cleanup.policy", "compact"),
                    new ConfigEntry("retention.ms", "86400000"),
                    new ConfigEntry("max.message.bytes", "1000"))) {
                alter(admin, wrong);
                assertThatThrownBy(() -> Setup.run(Infrastructure.kafka(), Infrastructure.registry(), (short) 1))
                        .hasMessageContaining(wrong.name());
                alter(admin, before(wrong));
            }
            // Longer than needed is no problem.
            alter(admin, new ConfigEntry("retention.ms", "-1"));
        }
        Setup.run(Infrastructure.kafka(), Infrastructure.registry(), (short) 1);
    }

    private static ConfigEntry before(ConfigEntry wrong) {
        return new ConfigEntry(
                wrong.name(),
                switch (wrong.name()) {
                    case "message.timestamp.type" -> "LogAppendTime";
                    case "cleanup.policy" -> "delete";
                    case "retention.ms" -> "-1";
                    default -> "2097152";
                });
    }

    private static void alter(Admin admin, ConfigEntry entry) throws Exception {
        ConfigResource topic = new ConfigResource(ConfigResource.Type.TOPIC, Topics.LABELS);
        admin.incrementalAlterConfigs(Map.of(topic, List.of(new AlterConfigOp(entry, AlterConfigOp.OpType.SET))))
                .all()
                .get();
    }
}
