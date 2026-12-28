package dev.sievepoint.domain;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * What a rule said about a payment.
 *
 * @param facts the values that the rule looked at, so that the answer can be explained when everything has changed
 */
public record RuleResult(String ruleId, int version, int points, Status status, Map<String, String> facts) {

    public enum Status {
        MATCHED,
        NOT_MATCHED,
        /** The rule could not be asked. The facts say why. */
        NOT_APPLICABLE
    }

    public RuleResult {
        facts = Collections.unmodifiableSortedMap(new TreeMap<>(facts));
    }

    public boolean matched() {
        return status == Status.MATCHED;
    }

    /** What the rule adds to the score. */
    public int added() {
        return matched() ? points : 0;
    }
}
