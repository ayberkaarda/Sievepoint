package dev.sievepoint.engine;

import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import io.micrometer.core.instrument.binder.kafka.KafkaStreamsMetrics;
import java.time.Clock;
import java.util.Properties;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StreamsConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class EngineConfiguration {

    private static final Logger log = LoggerFactory.getLogger(EngineConfiguration.class);

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean(destroyMethod = "close")
    SchemaRegistryClient schemaRegistry(EngineProperties properties) {
        return Schemas.client(properties.registry());
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    KafkaStreams streams(EngineProperties properties, SchemaRegistryClient registry, Clock clock) {
        KafkaStreams streams =
                new KafkaStreams(EngineTopology.create(registry, Ruleset.initial(), clock), settings(properties));
        streams.setUncaughtExceptionHandler(new Restart());
        streams.setStateListener((now, before) -> log.info("The engine went from {} to {}", before, now));
        return streams;
    }

    static Properties settings(EngineProperties properties) {
        Properties settings = new Properties();
        settings.put(StreamsConfig.APPLICATION_ID_CONFIG, Topics.ENGINE_GROUP);
        settings.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, properties.kafka());
        settings.put(StreamsConfig.STATE_DIR_CONFIG, properties.stateDirectory());
        settings.put(StreamsConfig.NUM_STREAM_THREADS_CONFIG, properties.threads());
        settings.put(StreamsConfig.NUM_STANDBY_REPLICAS_CONFIG, properties.standbys());
        settings.put(StreamsConfig.REPLICATION_FACTOR_CONFIG, properties.replication());
        // Reading a payment, changing the state and writing the decision happen together or not at all.
        settings.put(StreamsConfig.PROCESSING_GUARANTEE_CONFIG, StreamsConfig.EXACTLY_ONCE_V2);
        settings.put(
                StreamsConfig.COMMIT_INTERVAL_MS_CONFIG, properties.commit().toMillis());
        // A new installation decides about everything that is there already.
        settings.put(StreamsConfig.consumerPrefix(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG), "earliest");
        return settings;
    }

    @Bean
    KafkaStreamsMetrics streamsMetrics(KafkaStreams streams) {
        return new KafkaStreamsMetrics(streams);
    }

    @Bean
    HealthIndicator streamsHealthIndicator(KafkaStreams streams) {
        return () -> {
            KafkaStreams.State state = streams.state();
            return (state.isRunningOrRebalancing() ? Health.up() : Health.down())
                    .withDetail("state", state.name())
                    .build();
        };
    }
}
