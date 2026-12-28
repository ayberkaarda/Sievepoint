package dev.sievepoint.server.replay;

import dev.sievepoint.domain.Rule;
import dev.sievepoint.server.replay.PartitionReplay.OutOfStep;
import dev.sievepoint.server.replay.ReplayStore.ReplayRow;
import dev.sievepoint.server.rules.RuleBook;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Works on one replay at a time, in a process that does nothing else (docs/adr/0013). */
@Component
@ConditionalOnBooleanProperty("sievepoint.replay.worker")
class ReplayWorker {

    private static final Logger log = LoggerFactory.getLogger(ReplayWorker.class);

    /** Then the one who worked on it is dead. */
    private static final Duration SILENCE = Duration.ofMinutes(1);

    /** Nobody heard of this process for a while, for example because the database was away. */
    private static final class Taken extends RuntimeException {

        private static final long serialVersionUID = 1L;
    }

    private final ReplayStore store;
    private final Replayer replayer;
    private final RuleBook rules;

    ReplayWorker(ReplayStore store, Replayer replayer, RuleBook rules) {
        this.store = store;
        this.replayer = replayer;
        this.rules = rules;
    }

    @Scheduled(fixedDelayString = "${sievepoint.replay.ask}")
    void work() {
        store.claim(SILENCE).ifPresent(this::run);
    }

    private void run(ReplayRow replay) {
        if (replay.attempt() > ReplayStore.MOST_ATTEMPTS) {
            store.failed(replay, "Whoever worked on it died each time.");
            return;
        }
        AtomicLong payments = new AtomicLong();
        AtomicBoolean taken = new AtomicBoolean();
        try (ScheduledExecutorService heart = Executors.newSingleThreadScheduledExecutor()) {
            var _ = heart.scheduleWithFixedDelay(() -> beat(replay, payments.get(), taken), 1, 1, TimeUnit.SECONDS);
            try {
                Rule candidate = replay.ruleId() == null
                        ? null
                        : rules.version(replay.ruleId(), replay.version()).orElseThrow();
                ReplayReport report = replayer.replay(
                        candidate,
                        replay.from(),
                        replay.until(),
                        candidate == null ? Set.of() : store.fraud(),
                        count -> {
                            if (taken.get()) {
                                throw new Taken();
                            }
                            payments.accumulateAndGet(count, Math::max);
                        });
                store.done(replay, report);
                log.info("Replay {}: {} payments, {} identical", replay.id(), report.payments(), report.identical());
            } catch (InterruptedException e) {
                // The program stops. Somebody else takes over.
                Thread.currentThread().interrupt();
            } catch (Taken e) {
                log.warn("Somebody else works on replay {} by now", replay.id());
            } catch (OutOfStep e) {
                log.error("Replay {} is not possible", replay.id(), e);
                store.failed(replay, e.getMessage() + ".");
            } catch (RuntimeException e) {
                log.error("Replay {} failed", replay.id(), e);
                store.failed(replay, "It stopped with an error. The log of the server says more.");
            } finally {
                heart.shutdownNow();
            }
        }
    }

    private void beat(ReplayRow replay, long payments, AtomicBoolean taken) {
        try {
            if (!store.seen(replay, payments)) {
                taken.set(true);
            }
        } catch (RuntimeException e) {
            log.warn("Could not say that replay {} goes on: {}", replay.id(), e.toString());
        }
    }
}
