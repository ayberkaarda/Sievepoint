package dev.sievepoint.domain;

import dev.sievepoint.domain.RuleResult.Status;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Decides about payments, one after the other for each customer. The engine and the replay both use this class, so they
 * cannot differ.
 */
public final class Decider {

    private static final String WHY_NOT = "whyNot";

    private final Memory memory;

    public Decider(Memory memory) {
        this.memory = memory;
    }

    /** Decides about a payment and remembers it. */
    public Verdict decide(Payment payment, Ruleset ruleset) {
        return decide(payment, ruleset, List.of());
    }

    /**
     * Decides about a payment and remembers it.
     *
     * @param questions versions that are asked as well, as if they were in shadow. Their answers come after those of the
     *     set
     */
    public Verdict decide(Payment payment, Ruleset ruleset, List<Rule> questions) {
        String customer = payment.customer();
        Optional<PastPayment> known = memory.find(customer, payment.id(), payment.at());
        if (known.isPresent()) {
            return known.get().isTheSameAs(payment) ? new Verdict.Repeated() : new Verdict.Conflicting();
        }
        Optional<Profile> profile = memory.profile(customer);
        Lateness lateness =
                profile.map(before -> Grace.of(payment.at(), before.newest())).orElse(Lateness.ON_TIME);

        List<RuleResult> results = ruleset.rules().stream()
                .map(rule -> ask(rule, payment, profile, lateness))
                .toList();
        int score = score(results.stream());
        List<Shadow> shadows = Stream.concat(ruleset.shadows().stream(), questions.stream())
                .map(rule -> shadow(ask(rule, payment, profile, lateness), results, ruleset.limits(), lateness))
                .toList();
        remember(payment, profile, lateness);
        Outcome outcome = outcome(score, ruleset.limits(), lateness);
        return new Verdict.Decided(
                new Decision(payment, lateness, outcome, score, ruleset.revision(), results, shadows));
    }

    private static Shadow shadow(RuleResult candidate, List<RuleResult> live, Limits limits, Lateness lateness) {
        int score = score(Stream.concat(
                live.stream().filter(result -> !result.ruleId().equals(candidate.ruleId())), Stream.of(candidate)));
        return new Shadow(candidate, score, outcome(score, limits, lateness));
    }

    private static int score(Stream<RuleResult> results) {
        return Math.min(
                Limits.HIGHEST_SCORE, results.mapToInt(RuleResult::added).sum());
    }

    private static Outcome outcome(int score, Limits limits, Lateness lateness) {
        Outcome outcome = limits.outcome(score);
        return lateness == Lateness.TOO_LATE && outcome == Outcome.APPROVE ? Outcome.REVIEW : outcome;
    }

    private void remember(Payment payment, Optional<Profile> profile, Lateness lateness) {
        String customer = payment.customer();
        if (lateness == Lateness.TOO_LATE) {
            // Whoever sends it again gets no second answer, however old it is.
            memory.remember(
                    customer, PastPayment.tooLate(payment, profile.orElseThrow().newest()));
            return;
        }
        Profile after = profile.map(before -> before.with(payment)).orElseGet(() -> Profile.of(payment));
        memory.remember(customer, PastPayment.of(payment));
        memory.save(customer, after);
        forget(customer, after.newest());
    }

    /**
     * Forgets what no rule can ask for. The last payment before the grace period stays, however old it is: a late one
     * may still have to be compared with its place.
     */
    private void forget(String customer, Instant newest) {
        Instant before = newest.minus(Grace.KEPT);
        Instant needed = memory.lastUntil(customer, newest.minus(Grace.PERIOD))
                .map(PastPayment::at)
                .orElse(before);
        memory.forget(customer, needed.isBefore(before) ? needed : before);
    }

    private RuleResult ask(Rule rule, Payment payment, Optional<Profile> profile, Lateness lateness) {
        if (lateness == Lateness.TOO_LATE && rule.condition().needsHistory()) {
            return notApplicable(rule, "TOO_LATE");
        }
        return switch (rule.condition()) {
            case Condition.Amount amount ->
                result(
                        rule,
                        payment.amountCents() > amount.overCents(),
                        Map.of("amountCents", text(payment.amountCents())));
            case Condition.Velocity velocity -> velocity(rule, velocity, payment);
            case Condition.Travel travel -> travel(rule, travel, payment);
            case Condition.NewDevice device -> device(rule, device, payment, profile);
            case Condition.Spending spending -> spending(rule, spending, payment, profile);
            case Condition.SharedDevice _ -> notApplicable(rule, "ASKED_LATER");
        };
    }

    private RuleResult velocity(Rule rule, Condition.Velocity velocity, Payment payment) {
        List<PastPayment> before =
                memory.between(payment.customer(), payment.at().minus(velocity.window()), payment.at()).stream()
                        .filter(PastPayment::counts)
                        .toList();
        long count = before.size() + 1L;
        long sum = before.stream().mapToLong(PastPayment::amountCents).sum() + payment.amountCents();
        long measured = velocity.measure() == Condition.Velocity.Measure.COUNT ? count : sum;
        return result(rule, measured >= velocity.atLeast(), Map.of("payments", text(count), "sumCents", text(sum)));
    }

    private RuleResult travel(Rule rule, Condition.Travel travel, Payment payment) {
        Optional<PastPayment> last = memory.lastUntil(payment.customer(), payment.at());
        if (last.isEmpty()) {
            return notApplicable(rule, "NO_EARLIER_PAYMENT");
        }
        PastPayment before = last.get();
        long metres = before.place().metresTo(payment.place());
        Duration took = Duration.between(before.at(), payment.at());
        // Two payments in the same millisecond are not infinitely fast.
        // Rounded up, so it is over a limit exactly if the speed is.
        long kmh = Math.ceilDiv(metres * 3600, Math.max(1, took.toMillis()));
        return result(
                rule,
                kmh > travel.overKmh() && metres >= travel.fromKm() * 1000L,
                Map.of(
                        "fromCity", before.place().city(),
                        "fromCountry", before.place().country(),
                        "fromPayment", before.id(),
                        "metres", text(metres),
                        "seconds", text(took.toSeconds()),
                        "kmh", text(kmh)));
    }

    private static RuleResult device(
            Rule rule, Condition.NewDevice device, Payment payment, Optional<Profile> profile) {
        // The first device of a customer is new by nature.
        Optional<Instant> begin = profile.map(Profile::begin).filter(first -> first.isBefore(payment.at()));
        if (begin.isEmpty()) {
            return notApplicable(rule, "NO_EARLIER_PAYMENT");
        }
        Profile.Device known = profile.orElseThrow().devices().get(payment.device());
        Instant first = known == null || known.first().isAfter(payment.at()) ? payment.at() : known.first();
        Duration age = Duration.between(first, payment.at());
        return result(
                rule,
                begin.get().isBefore(first) && age.compareTo(device.newFor()) <= 0,
                Map.of(
                        "device",
                        payment.device(),
                        "firstSeen",
                        first.toString(),
                        "knownSeconds",
                        text(age.toSeconds())));
    }

    private static RuleResult spending(
            Rule rule, Condition.Spending spending, Payment payment, Optional<Profile> profile) {
        Profile.Day usual =
                profile.map(before -> before.usualBefore(payment.at())).orElse(new Profile.Day(0, 0));
        if (usual.payments() < spending.minPayments()) {
            return notApplicable(rule, "TOO_FEW_PAYMENTS");
        }
        // Not by the rounded mean, or a payment just below the limit could be over it.
        // With enough payments the product is larger than a long.
        long percent = BigInteger.valueOf(payment.amountCents())
                .multiply(BigInteger.valueOf(100 * usual.payments()))
                .divide(BigInteger.valueOf(usual.cents()))
                .longValueExact();
        return result(
                rule,
                percent >= spending.atLeastPercent(),
                Map.of(
                        "amountCents", text(payment.amountCents()),
                        "usualCents", text(usual.cents() / usual.payments()),
                        "payments", text(usual.payments()),
                        "percent", text(percent)));
    }

    private static RuleResult result(Rule rule, boolean matched, Map<String, String> facts) {
        return new RuleResult(
                rule.id(), rule.version(), rule.points(), matched ? Status.MATCHED : Status.NOT_MATCHED, facts);
    }

    private static RuleResult notApplicable(Rule rule, String why) {
        return new RuleResult(rule.id(), rule.version(), rule.points(), Status.NOT_APPLICABLE, Map.of(WHY_NOT, why));
    }

    private static String text(long value) {
        return Long.toString(value);
    }
}
