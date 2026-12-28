package dev.sievepoint.engine;

import static java.nio.charset.StandardCharsets.UTF_8;

import org.apache.kafka.common.header.Headers;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.processor.api.RecordMetadata;

/** Puts records aside byte for byte, with the reason in the headers. */
final class DeadLetters {

    static final String REASON = "sievepoint.reason";
    static final String DETAIL = "sievepoint.detail";
    static final String ORIGIN = "sievepoint.origin";

    /** There is another payment with the same ID and time. All other reasons come from {@code PaymentReader}. */
    static final String CONFLICT = "CONFLICT";

    private static final int LONGEST_DETAIL = 500;

    private DeadLetters() {}

    static void send(
            ProcessorContext<Object, Object> context, Record<byte[], byte[]> message, String reason, String detail) {
        Record<Object, Object> letter = message.withKey((Object) message.key()).withValue(message.value());
        Headers headers = letter.headers();
        headers.add(REASON, reason.getBytes(UTF_8));
        headers.add(
                DETAIL,
                detail.substring(0, Math.min(detail.length(), LONGEST_DETAIL)).getBytes(UTF_8));
        context.recordMetadata()
                .ifPresent(origin -> headers.add(ORIGIN, place(origin).getBytes(UTF_8)));
        context.forward(letter, EngineTopology.DEAD_LETTERS);
    }

    private static String place(RecordMetadata origin) {
        return "%s-%d@%d".formatted(origin.topic(), origin.partition(), origin.offset());
    }
}
