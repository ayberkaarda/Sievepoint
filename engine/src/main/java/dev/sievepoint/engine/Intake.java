package dev.sievepoint.engine;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.domain.InvalidPayment;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.engine.TransactionReader.Malformed;
import dev.sievepoint.schemas.Wire;
import java.time.Instant;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.processor.api.RecordMetadata;

/** Makes payments out of records. What is not a payment goes to the dead letters, so it cannot stop the others. */
final class Intake implements Processor<byte[], byte[], Object, Object> {

    static final String REASON = "sievepoint.reason";
    static final String DETAIL = "sievepoint.detail";
    static final String ORIGIN = "sievepoint.origin";

    enum Reason {
        /** The bytes cannot be read. */
        MALFORMED,
        /** They can be read, but the values cannot be true. */
        INVALID,
        /** The key is not the customer, so the history of the customer is on another partition. */
        WRONG_KEY
    }

    private final TransactionReader reader;
    private ProcessorContext<Object, Object> context;

    Intake(TransactionReader reader) {
        this.reader = reader;
    }

    @Override
    public void init(ProcessorContext<Object, Object> newContext) {
        context = newContext;
    }

    @Override
    public void process(Record<byte[], byte[]> message) {
        Payment payment;
        try {
            payment = Wire.fromWire(reader.read(message.value()));
            payment.requirePast(Instant.ofEpochMilli(message.timestamp()));
        } catch (Malformed e) {
            putAside(message, Reason.MALFORMED, e.getMessage());
            return;
        } catch (InvalidPayment e) {
            putAside(message, Reason.INVALID, e.getMessage());
            return;
        }
        if (message.key() == null || !payment.customer().equals(new String(message.key(), UTF_8))) {
            putAside(message, Reason.WRONG_KEY, "the key of the record is not the customer");
            return;
        }
        context.forward(message.withKey(payment.customer()).withValue(payment), EngineTopology.DECIDE);
    }

    private void putAside(Record<byte[], byte[]> message, Reason reason, String detail) {
        Record<Object, Object> letter = message.withKey((Object) message.key()).withValue(message.value());
        Headers headers = letter.headers();
        headers.add(REASON, reason.name().getBytes(UTF_8));
        headers.add(DETAIL, detail.getBytes(UTF_8));
        context.recordMetadata()
                .ifPresent(origin -> headers.add(ORIGIN, place(origin).getBytes(UTF_8)));
        context.forward(letter, EngineTopology.DEAD_LETTERS);
    }

    private static String place(RecordMetadata origin) {
        return "%s-%d@%d".formatted(origin.topic(), origin.partition(), origin.offset());
    }
}
