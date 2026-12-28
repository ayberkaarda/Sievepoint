package dev.sievepoint.engine;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.domain.Decision;
import dev.sievepoint.domain.RuleResult;
import dev.sievepoint.domain.Shadow;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;

/**
 * What can be seen from outside while the engine works. If a transaction is given up, its payments are decided and
 * counted again, so these numbers are for watching. The topics have the exact ones.
 */
final class Telemetry {

    private final MeterRegistry meters;
    private final Propagator propagator;
    private final Timer delay;
    private final AtomicLong revision = new AtomicLong();

    Telemetry(MeterRegistry meters, Propagator propagator) {
        this.meters = meters;
        this.propagator = propagator;
        this.delay = Timer.builder("sievepoint.decision.delay")
                .description("From the arrival of a payment in Kafka to its decision, without the commit")
                .publishPercentileHistogram()
                .minimumExpectedValue(Duration.ofMillis(1))
                .maximumExpectedValue(Duration.ofMinutes(1))
                .register(meters);
        Gauge.builder("sievepoint.ruleset.revision", revision, AtomicLong::doubleValue)
                .description("The newest rules that this instance decides with")
                .register(meters);
    }

    void decided(Decision decision, Instant received, Instant now) {
        delay.record(Duration.between(received, now));
        revision.accumulateAndGet(decision.revision(), Math::max);
        count(
                "sievepoint.decisions",
                "outcome",
                decision.outcome().name(),
                "lateness",
                decision.lateness().name());
        for (RuleResult result : decision.results()) {
            matched(result, "live");
        }
        for (Shadow shadow : decision.shadows()) {
            matched(shadow.result(), "shadow");
        }
    }

    private void matched(RuleResult result, String mode) {
        if (result.matched()) {
            count("sievepoint.rule.matches", "rule", result.ruleId(), "mode", mode);
        }
    }

    void refused(String reason) {
        count("sievepoint.payments.refused", "reason", reason);
    }

    void repeated() {
        count("sievepoint.payments.repeated");
    }

    void alert(RuleResult result) {
        count("sievepoint.alerts", "rule", result.ruleId());
    }

    private void count(String name, String... tags) {
        meters.counter(name, tags).increment();
    }

    /**
     * Does something as a part of the trace that the record belongs to. If it belongs to none, a new one may begin here.
     * Records that are written meanwhile with these headers belong to it as well.
     */
    void trace(String name, Headers headers, Runnable work) {
        Span span = propagator.extract(headers, Telemetry::header).name(name).start();
        try {
            // Most payments are not part of any trace, and their decisions need not carry that.
            if (Boolean.TRUE.equals(span.context().sampled())) {
                propagator.inject(span.context(), headers, (target, key, value) -> {
                    target.remove(key);
                    target.add(key, value.getBytes(UTF_8));
                });
            }
            work.run();
        } catch (RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }

    private static String header(Headers headers, String key) {
        Header header = headers.lastHeader(key);
        return header == null || header.value() == null ? null : new String(header.value(), UTF_8);
    }
}
