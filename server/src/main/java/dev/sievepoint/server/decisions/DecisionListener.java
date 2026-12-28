package dev.sievepoint.server.decisions;

import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.util.ArrayList;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.Deserializer;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Copies the decisions from Kafka to the database. */
@Component
class DecisionListener {

    private final DecisionStore store;
    private final Deserializer<Decision> deserializer;

    DecisionListener(DecisionStore store, SchemaRegistryClient registry) {
        this.store = store;
        this.deserializer = Schemas.deserializer(registry);
    }

    /** The offsets are committed afterwards. If something fails the whole batch comes again, for as long as it takes. */
    @KafkaListener(id = "decisions", idIsGroup = false, topics = Topics.DECISIONS)
    void store(List<ConsumerRecord<String, byte[]>> messages) {
        List<Decision> decisions = new ArrayList<>(messages.size());
        for (ConsumerRecord<String, byte[]> message : messages) {
            decisions.add(deserializer.deserialize(message.topic(), message.value()));
        }
        store.add(decisions);
    }
}
