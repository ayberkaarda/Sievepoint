package dev.sievepoint.engine;

import dev.sievepoint.schemas.Topics;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.streams.KafkaStreams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Starts the engine as soon as there are rules. Without them it could only approve everything or stop, so payments wait
 * in Kafka until the server has published the first set.
 */
@Component
class Start implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Start.class);
    private static final Duration AGAIN = Duration.ofSeconds(1);

    private final KafkaStreams streams;
    private final EngineProperties properties;
    private volatile Thread waiting;

    Start(KafkaStreams streams, EngineProperties properties) {
        this.streams = streams;
        this.properties = properties;
    }

    @Override
    public void start() {
        waiting = Thread.ofPlatform().name("start-engine").start(this::startWithRules);
    }

    private void startWithRules() {
        try {
            for (int asked = 0; !thereAreRules(); asked++) {
                if (asked % 30 == 0) {
                    log.info("Waiting for the first rules");
                }
                Thread.sleep(AGAIN);
            }
            streams.start();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean thereAreRules() {
        TopicPartition rules = new TopicPartition(Topics.RULESETS, 0);
        try (KafkaConsumer<byte[], byte[]> consumer = new KafkaConsumer<>(
                Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.kafka()),
                new ByteArrayDeserializer(),
                new ByteArrayDeserializer())) {
            return consumer.endOffsets(List.of(rules), Duration.ofSeconds(10)).get(rules) > 0;
        } catch (KafkaException e) {
            log.warn("Cannot ask for rules yet: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public void stop() {
        Thread starting = waiting;
        waiting = null;
        starting.interrupt();
        try {
            starting.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        EngineConfiguration.leave(streams);
    }

    @Override
    public boolean isRunning() {
        return waiting != null;
    }
}
