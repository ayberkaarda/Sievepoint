package dev.sievepoint.server.decisions;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.FraudLabel;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.serialization.Deserializer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Copies decisions, and what turned out to be fraud, from Kafka to the database. */
@Component
class DecisionListener {

    private static final Logger log = LoggerFactory.getLogger(DecisionListener.class);

    private final DecisionService service;
    private final Deserializer<Decision> deserializer;
    private final Deserializer<FraudLabel> labels;
    private final Propagator propagator;
    private final Timer visible;

    DecisionListener(
            DecisionService service, SchemaRegistryClient registry, MeterRegistry meters, Propagator propagator) {
        this.service = service;
        this.deserializer = Schemas.deserializer(registry);
        this.labels = Schemas.deserializer(registry);
        this.propagator = propagator;
        this.visible = Timer.builder("sievepoint.decision.visible")
                .description("From the arrival of a payment in Kafka until its decision is in the database")
                .publishPercentileHistogram()
                .minimumExpectedValue(Duration.ofMillis(1))
                .maximumExpectedValue(Duration.ofMinutes(1))
                .register(meters);
    }

    /** The offsets are committed afterwards. If something fails the whole batch comes again, for as long as it takes. */
    @KafkaListener(
            id = "decisions",
            idIsGroup = false,
            topics = Topics.DECISIONS,
            concurrency = "${sievepoint.decisions.threads}")
    void store(List<ConsumerRecord<String, byte[]>> messages) {
        List<Decision> decisions = new ArrayList<>(messages.size());
        List<Span> spans = new ArrayList<>();
        for (ConsumerRecord<String, byte[]> message : messages) {
            decisions.add(deserializer.deserialize(message.topic(), message.value()));
            // The engine only sends it for payments that are traced.
            if (message.headers().lastHeader("traceparent") != null) {
                quietly(() -> spans.add(propagator
                        .extract(message.headers(), DecisionListener::header)
                        .name("store decision")
                        .start()));
            }
        }
        try {
            service.add(decisions);
        } catch (RuntimeException e) {
            spans.forEach(span -> quietly(() -> span.error(e)));
            throw e;
        } finally {
            spans.forEach(span -> quietly(span::end));
        }
        Instant now = Instant.now();
        decisions.forEach(decision -> quietly(() -> visible.record(Duration.between(decision.getReceivedAt(), now))));
    }

    /** Whatever happens to a number or a trace, the decisions are stored. */
    private static void quietly(Runnable watching) {
        try {
            watching.run();
        } catch (RuntimeException e) {
            log.warn("Could not write down what happened: {}", e.toString());
        }
    }

    private static @Nullable String header(Headers headers, String key) {
        Header header = headers.lastHeader(key);
        return header == null || header.value() == null ? null : new String(header.value(), UTF_8);
    }

    @KafkaListener(id = "labels", idIsGroup = false, topics = Topics.LABELS)
    void label(List<ConsumerRecord<String, byte[]>> messages) {
        service.label(messages.stream()
                .map(message -> labels.deserialize(message.topic(), message.value()))
                .toList());
    }
}
