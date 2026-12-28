package dev.sievepoint.engine;

import dev.sievepoint.domain.Payment;
import dev.sievepoint.schemas.PaymentReader;
import dev.sievepoint.schemas.PaymentReader.Refused;
import java.time.Instant;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;

/** Makes payments out of records. What is not a payment goes to the dead letters, so it cannot stop the others. */
final class Intake implements Processor<byte[], byte[], Object, Object> {

    private final PaymentReader reader;
    private final Telemetry telemetry;
    private ProcessorContext<Object, Object> context;

    Intake(PaymentReader reader, Telemetry telemetry) {
        this.reader = reader;
        this.telemetry = telemetry;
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
            payment = reader.read(
                    message.key(),
                    message.value(),
                    context.recordMetadata().orElseThrow().partition(),
                    Instant.ofEpochMilli(message.timestamp()));
        } catch (Refused e) {
            telemetry.refused(e.reason().name());
            DeadLetters.send(context, message, e.reason().name(), e.getMessage());
            return;
        }
        context.forward(
                message.withKey(payment.customer()).withValue(new Arrived(payment, message.value())),
                EngineTopology.DECIDE);
    }
}
