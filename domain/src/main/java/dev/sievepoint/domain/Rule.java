package dev.sievepoint.domain;

import java.util.Objects;

/**
 * One version of a rule. A version never changes; whoever wants another limit makes another version.
 *
 * @param points what a payment gets if the condition holds
 */
public record Rule(String id, int version, int points, Condition condition) {

    public Rule {
        if (id == null || !id.matches("[a-z][a-z0-9-]{0,39}")) {
            throw new IllegalArgumentException("the ID of a rule has small letters, digits and hyphens");
        }
        if (version < 1) {
            throw new IllegalArgumentException("versions begin with 1");
        }
        if (points < 1 || points > Limits.HIGHEST_SCORE) {
            throw new IllegalArgumentException("points must be between 1 and " + Limits.HIGHEST_SCORE);
        }
        Objects.requireNonNull(condition, "condition");
    }
}
