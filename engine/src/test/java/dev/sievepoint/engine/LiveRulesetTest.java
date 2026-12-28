package dev.sievepoint.engine;

import static org.assertj.core.api.Assertions.assertThat;

import dev.sievepoint.domain.Limits;
import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.schemas.LiveRules;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Wire;
import io.confluent.kafka.schemaregistry.client.MockSchemaRegistryClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.propagation.Propagator;
import java.util.List;
import org.apache.kafka.streams.processor.api.MockProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.junit.jupiter.api.Test;

class LiveRulesetTest {

    private final MockSchemaRegistryClient registry = new MockSchemaRegistryClient();
    private final MockProcessorContext<Void, Void> context = new MockProcessorContext<>();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final Telemetry telemetry = new Telemetry(meters, Propagator.NOOP);

    private LiveRuleset.Keep keep() {
        LiveRuleset.Keep keep = new LiveRuleset.Keep(registry, telemetry);
        keep.init(context);
        return keep;
    }

    private Record<String, byte[]> revision(long revision) {
        LiveRules rules = Wire.toWire(new Ruleset(revision, Limits.DEFAULT, List.of()));
        return new Record<>(
                Long.toString(revision), Schemas.<LiveRules>serializer(registry).serialize(Topics.RULESETS, rules), 0);
    }

    /** Kafka Streams reads what is there already with one processor and what comes afterwards with another. */
    @Test
    void anotherProcessorOnTheSameStoreDoesNotGoBack() throws Exception {
        Schemas.register(registry);
        var store = LiveRuleset.store().build();
        store.init(context.getStateStoreContext(), store);
        context.addStateStore(store);

        keep().process(revision(10));
        LiveRuleset.Keep after = keep();
        after.process(revision(9));
        assertThat(new LiveRuleset(context, registry).get().revision()).isEqualTo(10);
        assertThat(meters.get("sievepoint.ruleset.revision").gauge().value()).isEqualTo(10);

        after.process(revision(11));
        assertThat(new LiveRuleset(context, registry).get().revision()).isEqualTo(11);
    }
}
