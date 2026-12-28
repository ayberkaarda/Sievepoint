package dev.sievepoint.engine;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.nio.ByteBuffer;
import java.time.Instant;
import org.apache.kafka.common.utils.Bytes;

/**
 * The key of a payment in the history: customer, zero, time, ID. RocksDB sorts by bytes, so the payments of a customer
 * lie next to each other, the oldest first. No ID has a zero in it, because payments with control characters are
 * refused.
 */
record HistoryKey(String customer, Instant at, String id) {

    /** Later than every payment can be. */
    static final Instant END_OF_TIME = Instant.ofEpochMilli(Long.MAX_VALUE);

    /** Behind every ID: this byte does not occur in UTF-8. */
    private static final byte LAST = (byte) 0xff;

    Bytes bytes() {
        return key(customer, at, id.getBytes(UTF_8));
    }

    /** The first possible key at a time. */
    static Bytes from(String customer, Instant at) {
        return key(customer, at, new byte[0]);
    }

    /** Behind every key at a time. */
    static Bytes until(String customer, Instant at) {
        return key(customer, at, new byte[] {LAST});
    }

    static HistoryKey read(Bytes key) {
        ByteBuffer bytes = ByteBuffer.wrap(key.get());
        int zero = 0;
        while (bytes.get(zero) != 0) {
            zero++;
        }
        String customer = UTF_8.decode(bytes.slice(0, zero)).toString();
        Instant at = Instant.ofEpochMilli(bytes.getLong(zero + 1));
        int id = zero + 1 + Long.BYTES;
        return new HistoryKey(
                customer, at, UTF_8.decode(bytes.slice(id, bytes.limit() - id)).toString());
    }

    private static Bytes key(String customer, Instant at, byte[] id) {
        byte[] owner = customer.getBytes(UTF_8);
        return Bytes.wrap(ByteBuffer.allocate(owner.length + 1 + Long.BYTES + id.length)
                .put(owner)
                .put((byte) 0)
                .putLong(at.toEpochMilli())
                .put(id)
                .array());
    }
}
