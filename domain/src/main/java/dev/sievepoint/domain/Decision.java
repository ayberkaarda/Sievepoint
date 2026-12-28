package dev.sievepoint.domain;

import java.util.List;

/**
 * The answer to a payment. Everything in it follows from the payment, the history of the customer and the rules. The
 * time of day is not in it, so two runs can be compared.
 *
 * @param revision the set of rules that was live
 * @param results every live rule, also those that did not match
 */
public record Decision(
        Payment payment, Lateness lateness, Outcome outcome, int score, long revision, List<RuleResult> results) {

    public Decision {
        results = List.copyOf(results);
    }
}
