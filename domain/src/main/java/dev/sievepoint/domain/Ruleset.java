package dev.sievepoint.domain;

import java.time.Duration;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * All rules that are used at the same time. It changes only as a whole and gets a new revision then, so no payment is
 * decided by half of a change.
 *
 * @param rules the ones that decide
 * @param shadows candidates that are asked about every payment as well and decide nothing. At most one version of each
 *     rule, whether it is live or not
 */
public record Ruleset(long revision, Limits limits, List<Rule> rules, List<Rule> shadows) {

    public static final int MOST_RULES = 50;
    public static final int MOST_SHADOWS = 5;

    public Ruleset {
        rules = checked(rules, "live", MOST_RULES);
        shadows = checked(shadows, "in shadow", MOST_SHADOWS);
        if (shadows.stream().anyMatch(rules::contains)) {
            throw new IllegalArgumentException("a version cannot be live and in shadow");
        }
        if (shadows.stream().anyMatch(rule -> rule.condition() instanceof Condition.SharedDevice)) {
            throw new IllegalArgumentException("a rule about shared devices is never part of a score");
        }
    }

    /** A set without shadows. */
    public Ruleset(long revision, Limits limits, List<Rule> rules) {
        this(revision, limits, rules, List.of());
    }

    private static List<Rule> checked(List<Rule> rules, String what, int most) {
        Set<String> ids = new HashSet<>();
        if (!rules.stream().allMatch(rule -> ids.add(rule.id()))) {
            throw new IllegalArgumentException("only one version of a rule can be " + what);
        }
        if (rules.size() > most) {
            throw new IllegalArgumentException("at most %d rules can be %s".formatted(most, what));
        }
        // In a fixed order, so equal sets give equal decisions down to the last byte.
        return rules.stream().sorted(Comparator.comparing(Rule::id)).toList();
    }

    /** What an empty installation begins with. No rule is enough to hold a payment alone, and most pairs are. */
    public static Ruleset initial() {
        return new Ruleset(
                1,
                Limits.DEFAULT,
                List.of(
                        new Rule("impossible-travel", 1, 35, new Condition.Travel(900, 100)),
                        new Rule(
                                "velocity",
                                1,
                                30,
                                new Condition.Velocity(Condition.Velocity.Measure.COUNT, 5, Duration.ofMinutes(10))),
                        new Rule("amount", 1, 15, new Condition.Amount(1_000_00)),
                        new Rule("spending", 1, 25, new Condition.Spending(500, 5)),
                        new Rule("new-device", 1, 15, new Condition.NewDevice(Duration.ofHours(1))),
                        new Rule("shared-device", 1, 25, new Condition.SharedDevice(4, Duration.ofHours(24)))));
    }
}
