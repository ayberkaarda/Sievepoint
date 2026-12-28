package dev.sievepoint.server.cases;

import dev.sievepoint.schemas.Alert;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.Deserializer;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
class AlertListener {

    private final CaseService service;
    private final Deserializer<Alert> deserializer;

    AlertListener(CaseService service, SchemaRegistryClient registry) {
        this.service = service;
        this.deserializer = Schemas.deserializer(registry);
    }

    @KafkaListener(id = "alerts", idIsGroup = false, topics = Topics.ALERTS)
    void open(List<ConsumerRecord<String, byte[]>> messages) {
        service.alert(messages.stream()
                .map(message -> deserializer.deserialize(message.topic(), message.value()))
                .toList());
    }
}
