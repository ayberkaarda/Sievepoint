package dev.sievepoint.server.decisions;

import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.FraudLabel;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.util.ArrayList;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.Deserializer;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Copies decisions, and what turned out to be fraud, from Kafka to the database. */
@Component
class DecisionListener {

    private final DecisionService service;
    private final Deserializer<Decision> deserializer;
    private final Deserializer<FraudLabel> labels;

    DecisionListener(DecisionService service, SchemaRegistryClient registry) {
        this.service = service;
        this.deserializer = Schemas.deserializer(registry);
        this.labels = Schemas.deserializer(registry);
    }

    /** The offsets are committed afterwards. If something fails the whole batch comes again, for as long as it takes. */
    @KafkaListener(
            id = "decisions",
            idIsGroup = false,
            topics = Topics.DECISIONS,
            concurrency = "${sievepoint.decisions.threads}")
    void store(List<ConsumerRecord<String, byte[]>> messages) {
        List<Decision> decisions = new ArrayList<>(messages.size());
        for (ConsumerRecord<String, byte[]> message : messages) {
            decisions.add(deserializer.deserialize(message.topic(), message.value()));
        }
        service.add(decisions);
    }

    @KafkaListener(id = "labels", idIsGroup = false, topics = Topics.LABELS)
    void label(List<ConsumerRecord<String, byte[]>> messages) {
        service.label(messages.stream()
                .map(message -> labels.deserialize(message.topic(), message.value()))
                .toList());
    }
}
