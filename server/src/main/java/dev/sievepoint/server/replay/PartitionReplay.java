package dev.sievepoint.server.replay;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.sievepoint.domain.Decider;
import dev.sievepoint.domain.HeapMemory;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Rule;
import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.domain.Shadow;
import dev.sievepoint.domain.Verdict;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.PaymentReader;
import dev.sievepoint.schemas.PaymentReader.Refused;
import dev.sievepoint.schemas.Wire;
import dev.sievepoint.server.replay.ReplayReport.Comparison;
import dev.sievepoint.server.replay.ReplayReport.Counted;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongFunction;
import java.util.function.Predicate;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;

/**
 * Decides about the payments of one partition again. The engine works through a partition in order and writes one
 * decision for each new payment, so the two topics can be read side by side.
 */
final class PartitionReplay {

    private static final int MOST_DIFFERENT = 5;

    /** What is asked for. */
    record Question(
            @Nullable Rule candidate,
            @Nullable Instant from,
            @Nullable Instant until) {

        boolean about(Payment payment) {
            return (from == null || !payment.at().isBefore(from))
                    && (until == null || payment.at().isBefore(until));
        }
    }

    private final Question question;
    private final LongFunction<Ruleset> rules;
    private final Predicate<String> fraud;
    private final PaymentReader reader;
    private final Decider decider = new Decider(new HeapMemory());
    private final MessageDigest made = sha256();
    private final MessageDigest repeated = sha256();
    private final List<String> different = new ArrayList<>();
    private final Map<String, Long> outcomes = new TreeMap<>();
    private long payments;
    private long identical;
    private Counted both = Counted.NONE;
    private Counted onlyLive = Counted.NONE;
    private Counted onlyCandidate = Counted.NONE;
    private Counted neither = Counted.NONE;

    /**
     * @param rules the set of a revision
     * @param fraud whether a payment turned out to be fraud
     */
    PartitionReplay(Question question, LongFunction<Ruleset> rules, Predicate<String> fraud, PaymentReader reader) {
        this.question = question;
        this.rules = rules;
        this.fraud = fraud;
        this.reader = reader;
    }

    /** The topics do not belong together, or not any more. */
    static final class OutOfStep extends RuntimeException {

        private static final long serialVersionUID = 1L;

        OutOfStep(String message) {
            super(message);
        }
    }

    /**
     * What the engine decided.
     *
     * @param settled whether its payment is certainly among the ones that the replay reads. A younger decision can be
     *     about a payment that came after the replay began
     */
    record Made(Decision decision, boolean settled) {}

    /**
     * Goes on to the last payment that the engine is done with. All of them must have one decision, and there must be no
     * others.
     *
     * @param complete whether this partition of both topics is there from its beginning
     */
    void run(
            Iterator<ConsumerRecord<byte[], byte[]>> transactions,
            Iterator<Made> decisions,
            boolean complete,
            Runnable progress) {
        Decision next = null;
        boolean settled = false;
        Ruleset live = null;
        while (transactions.hasNext()) {
            ConsumerRecord<byte[], byte[]> message = transactions.next();
            Instant received = Instant.ofEpochMilli(message.timestamp());
            // If the first payments are not in the topic any more, their decisions belong to nothing.
            while (next == null || (!complete && next.getReceivedAt().isBefore(received))) {
                if (!decisions.hasNext()) {
                    next = null;
                    break;
                }
                Made made = decisions.next();
                next = made.decision();
                settled = made.settled();
                live = rules.apply(next.getRevision());
            }
            Payment payment;
            try {
                payment = reader.read(message.key(), message.value(), message.partition(), received);
            } catch (Refused e) {
                continue;
            }
            // Behind the last decision only repeated payments are allowed, and no rule is asked about those.
            Ruleset asked = live == null ? Ruleset.initial() : live;
            if (!(decider.decide(payment, asked, questions()) instanceof Verdict.Decided decided)) {
                continue;
            }
            if (next == null
                    || !payment.id().equals(next.getTransaction().getId())
                    || !payment.customer().equals(next.getTransaction().getCustomerId())) {
                if (complete) {
                    throw new OutOfStep("Payment %s was not the next one that was decided. That was %s"
                            .formatted(
                                    payment.id(),
                                    next == null
                                            ? "nothing"
                                            : next.getTransaction().getId()));
                }
                // Its decision is not in the topic any more. It still belongs to the history of the customer.
                continue;
            }
            if (question.about(payment)) {
                compare(next, decided.decision(), received);
                progress.run();
            }
            next = null;
        }
        if (complete) {
            if (next != null) {
                expectNewer(new Made(next, settled));
            }
            decisions.forEachRemaining(this::expectNewer);
        }
    }

    /** Behind the last payment there may only be decisions about payments that this replay does not know. */
    private void expectNewer(Made made) {
        Payment payment = Wire.fromWire(made.decision().getTransaction());
        if (made.settled() || !(decider.decide(payment, Ruleset.initial()) instanceof Verdict.Decided)) {
            throw new OutOfStep("There is one more decision about %s, and no payment for it".formatted(payment.id()));
        }
    }

    /** The candidate is asked in the way of a shadow, so one pass answers for both versions. */
    private List<Rule> questions() {
        return question.candidate() == null ? List.of() : List.of(question.candidate());
    }

    private void compare(Decision before, dev.sievepoint.domain.Decision again, Instant received) {
        List<Shadow> shadows = again.shadows();
        if (question.candidate() != null) {
            // Its answer is the last one, and the engine did not have the question.
            compare(again, shadows.getLast());
            shadows = shadows.subList(0, shadows.size() - 1);
        }
        Decision now = Wire.toWire(
                new dev.sievepoint.domain.Decision(
                        again.payment(),
                        again.lateness(),
                        again.outcome(),
                        again.score(),
                        again.revision(),
                        again.results(),
                        shadows),
                received,
                before.getDecidedAt());
        String was = Canonical.text(before);
        String is = Canonical.text(now);
        made.update(was.getBytes(UTF_8));
        repeated.update(is.getBytes(UTF_8));
        payments++;
        if (was.equals(is)) {
            identical++;
        } else if (different.size() < MOST_DIFFERENT) {
            different.add(again.payment().id());
        }
    }

    private void compare(dev.sievepoint.domain.Decision again, Shadow shadow) {
        boolean liveMatched = again.results().stream()
                .anyMatch(result -> result.ruleId().equals(shadow.result().ruleId()) && result.matched());
        boolean matched = shadow.result().matched();
        Counted one = new Counted(1, fraud.test(again.payment().id()) ? 1 : 0);
        if (liveMatched && matched) {
            both = both.plus(one);
        } else if (liveMatched) {
            onlyLive = onlyLive.plus(one);
        } else if (matched) {
            onlyCandidate = onlyCandidate.plus(one);
        } else {
            neither = neither.plus(one);
        }
        if (again.outcome() != shadow.outcome()) {
            outcomes.merge(again.outcome() + ">" + shadow.outcome(), 1L, Long::sum);
        }
    }

    /** One report about all partitions, in their order. */
    static ReplayReport report(List<PartitionReplay> partitions, boolean complete, boolean compared) {
        MessageDigest all = sha256();
        MessageDigest allRepeated = sha256();
        long payments = 0;
        long identical = 0;
        List<String> different = new ArrayList<>();
        Map<String, Long> outcomes = new TreeMap<>();
        Counted both = Counted.NONE;
        Counted onlyLive = Counted.NONE;
        Counted onlyCandidate = Counted.NONE;
        Counted neither = Counted.NONE;
        for (PartitionReplay partition : partitions) {
            all.update(partition.made.digest());
            allRepeated.update(partition.repeated.digest());
            payments += partition.payments;
            identical += partition.identical;
            different.addAll(partition.different);
            partition.outcomes.forEach((change, count) -> outcomes.merge(change, count, Long::sum));
            both = both.plus(partition.both);
            onlyLive = onlyLive.plus(partition.onlyLive);
            onlyCandidate = onlyCandidate.plus(partition.onlyCandidate);
            neither = neither.plus(partition.neither);
        }
        return new ReplayReport(
                payments,
                identical,
                different.stream().limit(MOST_DIFFERENT).toList(),
                HexFormat.of().formatHex(all.digest()),
                HexFormat.of().formatHex(allRepeated.digest()),
                complete,
                compared ? new Comparison(both, onlyLive, onlyCandidate, neither, outcomes) : null);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
