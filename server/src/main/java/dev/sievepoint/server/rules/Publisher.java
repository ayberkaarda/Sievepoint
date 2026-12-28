package dev.sievepoint.server.rules;

import dev.sievepoint.schemas.LiveRules;
import dev.sievepoint.schemas.Schemas;
import dev.sievepoint.schemas.Topics;
import dev.sievepoint.schemas.Wire;
import dev.sievepoint.server.rules.RuleStore.RevisionRow;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.common.serialization.Serializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tells the engines about new revisions. A change is stored first and sent afterwards, so it is neither lost if Kafka
 * is away nor sent if the database refuses it.
 */
@Component
@ConditionalOnBooleanProperty(value = "sievepoint.rules.publisher", matchIfMissing = true)
class Publisher {

    private static final Logger log = LoggerFactory.getLogger(Publisher.class);

    private final RuleStore store;
    private final TransactionTemplate transaction;
    private final KafkaTemplate<String, byte[]> kafka;
    private final Serializer<LiveRules> serializer;

    Publisher(
            RuleStore store,
            TransactionTemplate transaction,
            KafkaTemplate<String, byte[]> kafka,
            SchemaRegistryClient registry) {
        this.store = store;
        this.transaction = transaction;
        this.kafka = kafka;
        this.serializer = Schemas.serializer(registry);
    }

    @Scheduled(fixedDelayString = "${sievepoint.rules.publish}")
    void publish() {
        inTurn(() -> {
            for (RevisionRow revision : store.unpublished()) {
                send(revision);
                store.published(revision.revision());
                log.info("Published revision {} of the rules", revision.revision());
            }
        });
    }

    @Scheduled(fixedDelayString = "${sievepoint.rules.repeat}", initialDelayString = "${sievepoint.rules.repeat}")
    void repeat() {
        inTurn(() -> {
            if (store.unpublished().isEmpty()) {
                store.newest().ifPresent(this::send);
            }
        });
    }

    /** One instance at a time, or an old revision could arrive after a newer one. */
    private void inTurn(Runnable work) {
        try {
            transaction.executeWithoutResult(_ -> {
                if (store.tryLockPublishing()) {
                    work.run();
                }
            });
        } catch (RuntimeException e) {
            log.warn("Could not publish the rules, trying again: {}", e.toString());
        }
    }

    private void send(RevisionRow revision) {
        byte[] value = serializer.serialize(Topics.RULESETS, Wire.toWire(store.ruleset(revision)));
        try {
            // Longer than the producer tries, so afterwards it is certain that nothing is on its way.
            var _ = kafka.send(Topics.RULESETS, Long.toString(revision.revision()), value)
                    .get(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Kafka did not take the rules", e);
        }
    }
}
