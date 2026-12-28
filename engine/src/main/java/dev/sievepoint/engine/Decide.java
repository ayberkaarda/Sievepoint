package dev.sievepoint.engine;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.domain.Decider;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Verdict;
import dev.sievepoint.schemas.DeviceSighting;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.time.Clock;
import java.time.Instant;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;

/** Decides about each payment once. */
final class Decide implements Processor<String, Intake.Arrived, Object, Object> {

    private final SchemaRegistryClient registry;
    private final Clock clock;
    private ProcessorContext<Object, Object> context;
    private Decider decider;
    private LiveRuleset ruleset;

    Decide(SchemaRegistryClient registry, Clock clock) {
        this.registry = registry;
        this.clock = clock;
    }

    @Override
    public void init(ProcessorContext<Object, Object> newContext) {
        context = newContext;
        decider = new Decider(new StoredMemory(newContext));
        ruleset = new LiveRuleset(newContext, registry);
    }

    @Override
    public void process(Record<String, Intake.Arrived> message) {
        Payment payment = message.value().payment();
        switch (decider.decide(payment, ruleset.get())) {
            case Verdict.Decided decided -> {
                Instant received = Instant.ofEpochMilli(message.timestamp());
                context.forward(
                        message.withKey((Object) message.key())
                                .withValue(Wire.toWire(decided.decision(), received, clock.instant())),
                        EngineTopology.DECISIONS);
                context.forward(
                        message.withKey((Object) payment.device())
                                .withValue(new DeviceSighting(
                                        payment.device(),
                                        payment.at(),
                                        payment.id(),
                                        payment.customer(),
                                        decided.decision().revision())),
                        EngineTopology.SIGHTINGS);
            }
            case Verdict.Repeated _ -> {
                // The decision is in the topic already.
            }
            case Verdict.Conflicting _ ->
                DeadLetters.send(
                        context,
                        message.withKey(message.key().getBytes(UTF_8))
                                .withValue(message.value().bytes()),
                        DeadLetters.CONFLICT,
                        "another payment has this ID and this time");
        }
    }
}
