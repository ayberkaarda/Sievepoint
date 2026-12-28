package dev.sievepoint.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class LoadTest {

    @Test
    void aPercentileIsAValueThatWasMeasured() {
        long[] waits =
                LongStream.rangeClosed(1, 200).map(wait -> wait * 1_000_000).toArray();
        assertThat(Load.at(waits, 0.5)).isEqualTo(100);
        assertThat(Load.at(waits, 0.99)).isEqualTo(198);
        assertThat(Load.at(waits, 1)).isEqualTo(200);
        assertThat(Load.at(new long[] {3_000_000}, 0.5)).isEqualTo(3);
        assertThat(Load.at(new long[0], 0.99)).isNaN();
    }

    @Test
    void aSenderThatFailedOrHangsIsAnError() throws InterruptedException {
        Duration patience = Duration.ofMillis(10);
        Load.requireSent(CompletableFuture.completedFuture(null), patience);

        IllegalStateException problem = new IllegalStateException("Kafka did not take a payment");
        assertThatThrownBy(() -> Load.requireSent(CompletableFuture.failedFuture(problem), patience))
                .hasMessage("not everything was sent")
                .hasCause(problem);
        assertThatThrownBy(() -> Load.requireSent(new CompletableFuture<>(), patience))
                .hasMessage("sending did not end");
    }
}
