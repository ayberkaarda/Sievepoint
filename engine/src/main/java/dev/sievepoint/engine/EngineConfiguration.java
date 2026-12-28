package dev.sievepoint.engine;

import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.kafka.KafkaStreamsMetrics;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Clock;
import java.time.Duration;
import java.util.Properties;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.streams.CloseOptions;
import org.apache.kafka.streams.CloseOptions.GroupMembershipOperation;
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

    private static final Duration GOODBYE = Duration.ofSeconds(20);

    private static final Logger log = LoggerFactory.getLogger(EngineConfiguration.class);

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean(destroyMethod = "close")
    SchemaRegistryClient schemaRegistry(EngineProperties properties) {
        return Schemas.client(properties.registry());
    }

    @Bean(destroyMethod = "")
    KafkaStreams streams(
            EngineProperties properties,
            SchemaRegistryClient registry,
            Clock clock,
            MeterRegistry meters,
            Propagator propagator) {
        KafkaStreams streams = new KafkaStreams(
                EngineTopology.create(registry, clock, Setup.PARTITIONS, new Telemetry(meters, propagator)),
                settings(properties));
        streams.setUncaughtExceptionHandler(new Restart());
        streams.setStateListener((now, before) -> log.info("The engine went from {} to {}", before, now));
        return streams;
    }

    /** Tells the others, so that they take over at once instead of waiting for the session to end. */
    static void leave(KafkaStreams streams) {
        if (!streams.close(CloseOptions.groupMembershipOperation(GroupMembershipOperation.LEAVE_GROUP)
                .withTimeout(GOODBYE))) {
            log.warn("The engine did not stop in time. What it did not commit will be done again");
        }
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
        // What is put aside is larger than what came: the reason is added.
        settings.put(StreamsConfig.producerPrefix(ProducerConfig.MAX_REQUEST_SIZE_CONFIG), Setup.LARGEST_LETTER);
        // An instance that dies says nothing. Its payments wait until the others notice.
        settings.put(StreamsConfig.consumerPrefix(ConsumerConfig.SESSION_TIMEOUT_MS_CONFIG), 10_000);
        settings.put(StreamsConfig.consumerPrefix(ConsumerConfig.HEARTBEAT_INTERVAL_MS_CONFIG), 2_000);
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
            boolean fine = state.isRunningOrRebalancing();
            // Before it starts it waits for rules, which is no reason to start it again.
            return (fine ? Health.up() : state == KafkaStreams.State.CREATED ? Health.outOfService() : Health.down())
                    .withDetail("state", state.name())
                    .build();
        };
    }
}
