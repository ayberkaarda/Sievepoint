package dev.sievepoint.engine;

import dev.sievepoint.domain.Decider;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.Wire;
import java.time.Clock;
import java.time.Instant;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;

/** Decides about each payment. */
final class Decide implements Processor<String, Payment, String, Decision> {

    private final Ruleset ruleset;
    private final Clock clock;
    private ProcessorContext<String, Decision> context;

    Decide(Ruleset ruleset, Clock clock) {
        this.ruleset = ruleset;
        this.clock = clock;
    }

    @Override
    public void init(ProcessorContext<String, Decision> newContext) {
        context = newContext;
    }

    @Override
    public void process(Record<String, Payment> message) {
        Instant received = Instant.ofEpochMilli(message.timestamp());
        Decision decision = Wire.toWire(Decider.decide(message.value(), ruleset), received, clock.instant());
        context.forward(message.withValue(decision));
    }
}
