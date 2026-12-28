package dev.sievepoint.schemas;

import dev.sievepoint.domain.Limits;
import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Place;
import dev.sievepoint.domain.Rule;
import dev.sievepoint.domain.Ruleset;
import java.time.Instant;
import java.util.List;

/** Between the classes that Avro makes and the ones that the rules use. */
public final class Wire {

    private Wire() {}

    public static Transaction toWire(Payment payment) {
        return new Transaction(
                payment.id(),
                payment.customer(),
                payment.card(),
                payment.amountCents(),
                payment.currency(),
                payment.at(),
                payment.place().city(),
                payment.place().country(),
                payment.place().latitude(),
                payment.place().longitude(),
                payment.device(),
                payment.merchant());
    }

    /**
     * The payment that a record describes.
     *
     * @throws dev.sievepoint.domain.InvalidPayment if the values cannot be true
     */
    public static Payment fromWire(Transaction transaction) {
        return new Payment(
                transaction.getId(),
                transaction.getCustomerId(),
                transaction.getCardId(),
                transaction.getAmountCents(),
                transaction.getCurrency(),
                transaction.getOccurredAt(),
                new Place(
                        transaction.getCity(),
                        transaction.getCountry(),
                        transaction.getLatitude(),
                        transaction.getLongitude()),
                transaction.getDeviceId(),
                transaction.getMerchantId());
    }

    public static Decision toWire(dev.sievepoint.domain.Decision decision, Instant received, Instant decided) {
        return Decision.newBuilder()
                .setTransaction(toWire(decision.payment()))
                .setReceivedAt(received)
                .setDecidedAt(decided)
                .setLateness(Lateness.valueOf(decision.lateness().name()))
                .setOutcome(Outcome.valueOf(decision.outcome().name()))
                .setScore(decision.score())
                .setRevision(decision.revision())
                .setResults(decision.results().stream().map(Wire::toWire).toList())
                .setShadows(decision.shadows().stream()
                        .map(shadow -> new ShadowResult(
                                toWire(shadow.result()),
                                shadow.score(),
                                Outcome.valueOf(shadow.outcome().name())))
                        .toList())
                .build();
    }

    public static LiveRules toWire(Ruleset ruleset) {
        return new LiveRules(
                ruleset.revision(),
                ruleset.limits().review(),
                ruleset.limits().decline(),
                toWire(ruleset.rules()),
                toWire(ruleset.shadows()));
    }

    public static List<LiveRule> toWire(List<Rule> rules) {
        return rules.stream()
                .map(rule -> new LiveRule(
                        rule.id(),
                        rule.version(),
                        rule.points(),
                        Conditions.kind(rule.condition()).name(),
                        Conditions.parameters(rule.condition())))
                .toList();
    }

    /**
     * The rules that a record describes.
     *
     * @throws IllegalArgumentException if this program does not know a kind of rule, or a value is out of range
     */
    public static Ruleset fromWire(LiveRules live) {
        return new Ruleset(
                live.getRevision(),
                new Limits(live.getReviewFrom(), live.getDeclineFrom()),
                fromWire(live.getRules()),
                fromWire(live.getShadows()));
    }

    /**
     * Some rules, as {@link #toWire(List)} wrote them.
     *
     * @throws IllegalArgumentException if this program does not know a kind of rule, or a value is out of range
     */
    public static List<Rule> fromWire(List<LiveRule> rules) {
        return rules.stream()
                .map(rule -> new Rule(
                        rule.getRuleId(),
                        rule.getVersion(),
                        rule.getPoints(),
                        Conditions.of(rule.getKind(), rule.getParameters())))
                .toList();
    }

    public static RuleResult toWire(dev.sievepoint.domain.RuleResult result) {
        return new RuleResult(
                result.ruleId(),
                result.version(),
                result.points(),
                RuleStatus.valueOf(result.status().name()),
                result.facts());
    }
}
