package dev.sievepoint.engine;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.domain.InvalidPayment;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.engine.DeadLetters.Reason;
import dev.sievepoint.engine.TransactionReader.Malformed;
import dev.sievepoint.schemas.Wire;
import java.time.Instant;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;

/** Makes payments out of records. What is not a payment goes to the dead letters, so it cannot stop the others. */
final class Intake implements Processor<byte[], byte[], Object, Object> {

    private final TransactionReader reader;
    private ProcessorContext<Object, Object> context;

    Intake(TransactionReader reader) {
        this.reader = reader;
    }

    /** A payment and the bytes that it came in. */
    static final class Arrived {

        private final Payment payment;
        private final byte[] bytes;

        Arrived(Payment payment, byte[] bytes) {
            this.payment = payment;
            this.bytes = bytes;
        }

        Payment payment() {
            return payment;
        }

        byte[] bytes() {
            return bytes;
        }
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
            DeadLetters.send(context, message, Reason.MALFORMED, e.getMessage());
            return;
        } catch (InvalidPayment e) {
            DeadLetters.send(context, message, Reason.INVALID, e.getMessage());
            return;
        }
        if (message.key() == null || !payment.customer().equals(new String(message.key(), UTF_8))) {
            DeadLetters.send(context, message, Reason.WRONG_KEY, "the key of the record is not the customer");
            return;
        }
        context.forward(
                message.withKey(payment.customer()).withValue(new Arrived(payment, message.value())),
                EngineTopology.DECIDE);
    }
}
