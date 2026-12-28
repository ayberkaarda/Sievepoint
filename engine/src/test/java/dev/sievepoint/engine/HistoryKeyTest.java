package dev.sievepoint.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.apache.kafka.common.utils.Bytes;
import org.junit.jupiter.api.Test;

class HistoryKeyTest {

    private static final Instant NOON = Transactions.NOON;

    @Test
    void sortsByCustomerThenTimeThenId() {
        List<HistoryKey> keys = List.of(
                new HistoryKey("CUS-1", Instant.EPOCH, "TXN-9"),
                new HistoryKey("CUS-1", NOON.minusMillis(1), "TXN-9"),
                new HistoryKey("CUS-1", NOON, "TXN-1"),
                new HistoryKey("CUS-1", NOON, "TXN-1ü"),
                new HistoryKey("CUS-1", NOON.plusMillis(1), "TXN-0"),
                // Must not lie between the payments of CUS-1.
                new HistoryKey("CUS-10", NOON, "TXN-1"),
                new HistoryKey("CUS-2", Instant.EPOCH, "TXN-1"));

        List<Bytes> bytes = keys.stream().map(HistoryKey::bytes).toList();

        assertThat(bytes).isSorted();
        assertThat(bytes.stream().map(HistoryKey::read)).containsExactlyElementsOf(keys);
    }

    @Test
    void aRangeHasBothEnds() {
        Bytes key = new HistoryKey("CUS-1", NOON, "TXN-1").bytes();

        assertThat(Stream.of(HistoryKey.from("CUS-1", NOON), key, HistoryKey.until("CUS-1", NOON)))
                .isSorted();
        assertThat(HistoryKey.until("CUS-1", NOON.minusMillis(1))).isLessThan(key);
        assertThat(HistoryKey.from("CUS-1", NOON.plusMillis(1))).isGreaterThan(key);
    }
}
