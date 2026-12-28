package dev.sievepoint.engine;

import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Transaction;
import io.confluent.kafka.schemaregistry.avro.AvroSchema;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import io.confluent.kafka.schemaregistry.client.rest.exceptions.RestClientException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import org.apache.avro.AvroRuntimeException;
import org.apache.avro.Schema;
import org.apache.avro.io.BinaryDecoder;
import org.apache.avro.io.DecoderFactory;
import org.apache.avro.specific.SpecificDatumReader;

/**
 * Reads transactions. The deserializer of the registry throws the same exception for a broken record and for a registry
 * that is away. Here they are different: the first is put aside, and the second must not cost a payment.
 *
 * <p>Belongs to one thread.
 */
final class TransactionReader {

    private static final int HEAD = 1 + Integer.BYTES;

    /** How the registry says that it does not know an ID. */
    private static final int NOT_FOUND = 404;

    private final SchemaRegistryClient registry;
    private final Map<Integer, SpecificDatumReader<Transaction>> readers = new HashMap<>();
    private BinaryDecoder decoder;

    TransactionReader(SchemaRegistryClient registry) {
        this.registry = registry;
    }

    /** The bytes are not a transaction and never will be. */
    static final class Malformed extends Exception {

        Malformed(String message) {
            super(message);
        }

        Malformed(String message, Exception cause) {
            super(message, cause);
        }
    }

    /**
     * @throws Malformed if the record is broken
     * @throws UncheckedIOException if the registry does not answer; the same record can be read later
     */
    Transaction read(byte[] value) throws Malformed {
        if (value == null) {
            throw new Malformed("the record has no value");
        }
        if (value.length < HEAD || value[0] != 0) {
            throw new Malformed("the record does not begin with the ID of a schema");
        }
        SpecificDatumReader<Transaction> reader =
                readerFor(ByteBuffer.wrap(value).getInt(1));
        try {
            decoder = DecoderFactory.get().binaryDecoder(value, HEAD, value.length - HEAD, decoder);
            Transaction transaction = reader.read(null, decoder);
            if (!decoder.isEnd()) {
                throw new Malformed("there are bytes behind the transaction");
            }
            return transaction;
        } catch (IOException | AvroRuntimeException | IndexOutOfBoundsException | NegativeArraySizeException e) {
            throw new Malformed("the bytes do not fit their schema", e);
        }
    }

    private SpecificDatumReader<Transaction> readerFor(int id) throws Malformed {
        SpecificDatumReader<Transaction> known = readers.get(id);
        if (known != null) {
            return known;
        }
        Schema written;
        try {
            if (!(registry.getSchemaById(id) instanceof AvroSchema avro)) {
                throw new Malformed("schema %d is not an Avro schema".formatted(id));
            }
            written = avro.rawSchema();
        } catch (RestClientException e) {
            if (e.getStatus() == NOT_FOUND) {
                throw new Malformed("nobody knows schema %d".formatted(id), e);
            }
            throw new UncheckedIOException(new IOException("the schema registry failed", e));
        } catch (IOException e) {
            throw new UncheckedIOException("the schema registry does not answer", e);
        }
        SpecificDatumReader<Transaction> reader = Schemas.transactionReader(written);
        readers.put(id, reader);
        return reader;
    }
}
