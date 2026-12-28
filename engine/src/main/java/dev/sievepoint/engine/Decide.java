package dev.sievepoint.engine;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.domain.Condition;
import dev.sievepoint.domain.Decider;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Ruleset;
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
    private final Telemetry telemetry;
    private ProcessorContext<Object, Object> context;
    private Decider decider;
    private LiveRuleset ruleset;

    Decide(SchemaRegistryClient registry, Clock clock, Telemetry telemetry) {
        this.registry = registry;
        this.clock = clock;
        this.telemetry = telemetry;
    }

    @Override
    public void init(ProcessorContext<Object, Object> newContext) {
        context = newContext;
        decider = new Decider(new StoredMemory(newContext));
        ruleset = new LiveRuleset(newContext, registry);
    }

    @Override
    public void process(Record<String, Intake.Arrived> message) {
        telemetry.trace("decide", message.headers(), () -> decide(message));
    }

    private void decide(Record<String, Intake.Arrived> message) {
        Payment payment = message.value().payment();
        Ruleset live = ruleset.get();
        switch (decider.decide(payment, live)) {
            case Verdict.Decided decided -> {
                Instant received = Instant.ofEpochMilli(message.timestamp());
                Instant now = clock.instant();
                context.forward(
                        message.withKey((Object) message.key())
                                .withValue(Wire.toWire(decided.decision(), received, now)),
                        EngineTopology.DECISIONS);
                context.forward(
                        message.withKey((Object) payment.device())
                                .withValue(new DeviceSighting(
                                        payment.device(),
                                        payment.at(),
                                        payment.id(),
                                        payment.customer(),
                                        live.revision(),
                                        Wire.toWire(live.rules().stream()
                                                .filter(rule -> rule.condition() instanceof Condition.SharedDevice)
                                                .toList()))),
                        EngineTopology.SIGHTINGS);
                telemetry.decided(decided.decision(), received, now);
            }
            // The decision is in the topic already.
            case Verdict.Repeated _ -> telemetry.repeated();
            case Verdict.Conflicting _ -> {
                telemetry.refused(DeadLetters.CONFLICT);
                DeadLetters.send(
                        context,
                        message.withKey(message.key().getBytes(UTF_8))
                                .withValue(message.value().bytes()),
                        DeadLetters.CONFLICT,
                        "another payment has this ID and this time");
            }
        }
    }
}
