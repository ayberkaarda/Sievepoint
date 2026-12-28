package dev.sievepoint.schemas;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import org.apache.avro.message.BinaryMessageDecoder;
import org.apache.avro.message.BinaryMessageEncoder;

/**
 * How the engine writes its state. Nobody else reads it, so the registry does not know these schemas. Each value begins
 * with the fingerprint of its schema instead. Whoever changes one of them adds the old one to the decoder, with
 * {@code addSchema}, and the state of the version before can still be read.
 */
public final class StateFormat {

    static {
        Schemas.trustOwnClasses();
    }

    private static final BinaryMessageEncoder<StoredPayment> PAYMENT = StoredPayment.getEncoder();
    private static final BinaryMessageDecoder<StoredPayment> PAYMENTS = StoredPayment.getDecoder();
    private static final BinaryMessageEncoder<StoredProfile> PROFILE = StoredProfile.getEncoder();
    private static final BinaryMessageDecoder<StoredProfile> PROFILES = StoredProfile.getDecoder();

    private StateFormat() {}

    public static byte[] bytes(StoredPayment payment) {
        return write(PAYMENT, payment);
    }

    public static StoredPayment payment(byte[] bytes) {
        return read(PAYMENTS, bytes);
    }

    public static byte[] bytes(StoredProfile profile) {
        return write(PROFILE, profile);
    }

    public static StoredProfile profile(byte[] bytes) {
        return read(PROFILES, bytes);
    }

    private static <T> byte[] write(BinaryMessageEncoder<T> encoder, T value) {
        try {
            ByteBuffer buffer = encoder.encode(value);
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            return bytes;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static <T> T read(BinaryMessageDecoder<T> decoder, byte[] bytes) {
        try {
            return decoder.decode(bytes, null);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
