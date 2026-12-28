package dev.sievepoint.schemas;

import io.confluent.kafka.schemaregistry.CompatibilityLevel;
import io.confluent.kafka.schemaregistry.avro.AvroSchema;
import io.confluent.kafka.schemaregistry.avro.AvroSchemaUtils;
import io.confluent.kafka.schemaregistry.client.CachedSchemaRegistryClient;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import io.confluent.kafka.schemaregistry.client.rest.entities.Config;
import io.confluent.kafka.schemaregistry.client.rest.exceptions.RestClientException;
import io.confluent.kafka.serializers.KafkaAvroDeserializer;
import io.confluent.kafka.serializers.KafkaAvroSerializer;
import java.io.IOException;
import java.util.Map;
import org.apache.avro.Schema;
import org.apache.avro.specific.SpecificDatumReader;
import org.apache.avro.specific.SpecificRecord;
import org.apache.avro.util.ClassSecurityValidator;
import org.apache.kafka.common.serialization.Deserializer;
import org.apache.kafka.common.serialization.Serializer;

/** How the programs use the schema registry. */
public final class Schemas {

    private static final Map<String, SpecificRecord> OF_TOPICS = Map.of(
            Topics.TRANSACTIONS, new Transaction(),
            Topics.DECISIONS, new Decision(),
            Topics.RULESETS, new LiveRules(),
            Topics.LABELS, new FraudLabel(),
            Topics.SIGHTINGS, new DeviceSighting(),
            Topics.ALERTS, new Alert());

    static {
        trustOwnClasses();
    }

    private Schemas() {}

    /** Avro only makes objects of classes that somebody named. Ours are named here and nothing else is. */
    static void trustOwnClasses() {
        ClassSecurityValidator.setGlobal(ClassSecurityValidator.composite(
                ClassSecurityValidator.DEFAULT,
                candidate -> candidate.getPackageName().equals(Schemas.class.getPackageName())));
    }

    public static SchemaRegistryClient client(String url) {
        return new CachedSchemaRegistryClient(url, 100);
    }

    /**
     * Registers what this version of the programs writes. Afterwards the registry refuses a schema that older or newer
     * programs could not read.
     */
    public static void register(SchemaRegistryClient registry) throws IOException, RestClientException {
        for (Map.Entry<String, SpecificRecord> topic : OF_TOPICS.entrySet()) {
            String subject = topic.getKey() + "-value";
            registry.updateConfig(subject, new Config(CompatibilityLevel.FULL_TRANSITIVE.name));
            registry.register(subject, new AvroSchema(schemaOf(topic.getValue())));
        }
    }

    /** The schema as it is in its file, without what the generated classes add. */
    static Schema schemaOf(SpecificRecord empty) {
        return AvroSchemaUtils.getSchema(empty, false, false, true);
    }

    /** Reads transactions of any version. */
    public static SpecificDatumReader<Transaction> transactionReader(Schema written) {
        return new SpecificDatumReader<>(written, Transaction.getClassSchema());
    }

    /** Never registers anything: that is done once, before the programs start. */
    public static <T extends SpecificRecord> Serializer<T> serializer(SchemaRegistryClient registry) {
        @SuppressWarnings("unchecked") // It takes every Avro object.
        Serializer<T> serializer = (Serializer<T>) (Serializer<?>) new KafkaAvroSerializer(
                registry,
                Map.of(
                        "schema.registry.url", "given",
                        "auto.register.schemas", false,
                        "avro.remove.java.properties", true));
        return serializer;
    }

    public static <T extends SpecificRecord> Deserializer<T> deserializer(SchemaRegistryClient registry) {
        @SuppressWarnings("unchecked") // Fails with a ClassCastException if the topic holds something else.
        Deserializer<T> deserializer = (Deserializer<T>) (Deserializer<?>) new KafkaAvroDeserializer(
                registry, Map.of("schema.registry.url", "given", "specific.avro.reader", true));
        return deserializer;
    }
}
