package dev.sievepoint.domain;

import java.time.Duration;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * All rules that are live at the same time. It changes only as a whole and gets a new revision then, so no payment is
 * decided by half of a change.
 */
public record Ruleset(long revision, Limits limits, List<Rule> rules) {

    public static final int MOST_RULES = 50;

    public Ruleset {
        // In a fixed order, so equal sets give equal decisions down to the last byte.
        rules = rules.stream().sorted(Comparator.comparing(Rule::id)).toList();
        Set<String> ids = new HashSet<>();
        if (!rules.stream().allMatch(rule -> ids.add(rule.id()))) {
            throw new IllegalArgumentException("only one version of a rule can be live");
        }
        if (rules.size() > MOST_RULES) {
            throw new IllegalArgumentException("at most %d rules can be live".formatted(MOST_RULES));
        }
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
                        new Rule("new-device", 1, 15, new Condition.NewDevice())));
    }
}
