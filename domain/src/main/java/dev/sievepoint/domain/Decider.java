package dev.sievepoint.domain;

import dev.sievepoint.domain.RuleResult.Status;
import java.util.List;
import java.util.Map;

/** Asks every rule about a payment and adds up the points. */
public final class Decider {

    private Decider() {}

    public static Decision decide(Payment payment, Ruleset ruleset) {
        List<RuleResult> results =
                ruleset.rules().stream().map(rule -> ask(rule, payment)).toList();
        int score = Math.min(
                Limits.HIGHEST_SCORE,
                results.stream().mapToInt(RuleResult::added).sum());
        return new Decision(payment, ruleset.limits().outcome(score), score, ruleset.revision(), results);
    }

    private static RuleResult ask(Rule rule, Payment payment) {
        return switch (rule.condition()) {
            case Condition.Amount amount ->
                result(
                        rule,
                        payment.amountCents() > amount.overCents(),
                        Map.of("amountCents", Long.toString(payment.amountCents())));
        };
    }

    private static RuleResult result(Rule rule, boolean matched, Map<String, String> facts) {
        return new RuleResult(
                rule.id(), rule.version(), rule.points(), matched ? Status.MATCHED : Status.NOT_MATCHED, facts);
    }
}
