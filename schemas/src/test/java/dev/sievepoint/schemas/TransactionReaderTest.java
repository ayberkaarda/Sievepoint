package dev.sievepoint.schemas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.sievepoint.schemas.TransactionReader.Malformed;
import io.confluent.kafka.schemaregistry.ParsedSchema;
import io.confluent.kafka.schemaregistry.avro.AvroSchema;
import io.confluent.kafka.schemaregistry.client.MockSchemaRegistryClient;
import io.confluent.kafka.schemaregistry.client.rest.exceptions.RestClientException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericDatumWriter;
import org.apache.avro.generic.GenericRecord;
import org.apache.avro.io.BinaryEncoder;
import org.apache.avro.io.EncoderFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TransactionReaderTest {

    private final MockSchemaRegistryClient registry = new MockSchemaRegistryClient();
    private final TransactionReader reader = new TransactionReader(registry);
    private final Transaction transaction = new Transaction(
            "TXN-1",
            "CUS-1",
            "CRD-1",
            640_00L,
            "EUR",
            Instant.parse("2026-03-01T12:00:00Z"),
            "Berlin",
            "DE",
            52.52,
            13.405,
            "DEV-1",
            "MER-1");
    private byte[] written;

    @BeforeEach
    void write() throws IOException, RestClientException {
        Schemas.register(registry);
        written = Schemas.<Transaction>serializer(registry).serialize(Topics.TRANSACTIONS, transaction);
    }

    @Test
    void readsWhatWasWritten() throws Malformed {
        assertThat(reader.read(written)).isEqualTo(transaction);
    }

    @Test
    void everyBeginningOfARecordIsMalformed() {
        for (int length = 0; length < written.length; length++) {
            byte[] part = Arrays.copyOf(written, length);
            assertThatThrownBy(() -> reader.read(part)).isInstanceOf(Malformed.class);
        }
        assertThatThrownBy(() -> reader.read(Arrays.copyOf(written, written.length + 1)))
                .isInstanceOf(Malformed.class);
        assertThatThrownBy(() -> reader.read(null)).isInstanceOf(Malformed.class);
    }

    @Test
    void aSchemaThatNobodyKnowsIsMalformed() {
        byte[] unknown = ByteBuffer.wrap(written.clone()).putInt(1, 4711).array();
        assertThatThrownBy(() -> reader.read(unknown))
                .isInstanceOf(Malformed.class)
                .hasMessageContaining("4711");
    }

    @Test
    void aSilentRegistryIsNotTheFaultOfTheRecord() {
        TransactionReader withoutRegistry = new TransactionReader(new MockSchemaRegistryClient() {
            @Override
            public ParsedSchema getSchemaById(int id) throws IOException {
                throw new IOException("connection refused");
            }
        });
        assertThatThrownBy(() -> withoutRegistry.read(written)).isInstanceOf(UncheckedIOException.class);

        TransactionReader withBrokenRegistry = new TransactionReader(new MockSchemaRegistryClient() {
            @Override
            public ParsedSchema getSchemaById(int id) throws RestClientException {
                throw new RestClientException("no leader", 500, 50001);
            }
        });
        assertThatThrownBy(() -> withBrokenRegistry.read(written)).isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void readsRecordsOfANewerSender() throws Exception {
        List<Schema.Field> fields = new ArrayList<>(Transaction.getClassSchema().getFields().stream()
                .map(field -> new Schema.Field(field, field.schema()))
                .toList());
        fields.add(3, new Schema.Field("channel", Schema.create(Schema.Type.STRING), null, "UNKNOWN"));
        Schema newer = Schema.createRecord("Transaction", null, "dev.sievepoint.schemas", false, fields);
        assertThat(registry.testCompatibility(Topics.TRANSACTIONS + "-value", new AvroSchema(newer)))
                .isTrue();
        int id = registry.register(Topics.TRANSACTIONS + "-value", new AvroSchema(newer));

        GenericRecord sent = new GenericData.Record(newer);
        Transaction.getClassSchema().getFields().forEach(field -> sent.put(field.name(), plain(field)));
        sent.put("channel", "ONLINE");

        assertThat(reader.read(encode(id, newer, sent))).isEqualTo(transaction);
    }

    private Object plain(Schema.Field field) {
        return field.name().equals("occurredAt")
                ? transaction.getOccurredAt().toEpochMilli()
                : transaction.get(field.pos());
    }

    private static byte[] encode(int id, Schema schema, GenericRecord sent) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(0);
        bytes.write(ByteBuffer.allocate(Integer.BYTES).putInt(id).array());
        BinaryEncoder encoder = EncoderFactory.get().binaryEncoder(bytes, null);
        new GenericDatumWriter<GenericRecord>(schema).write(sent, encoder);
        encoder.flush();
        return bytes.toByteArray();
    }
}
