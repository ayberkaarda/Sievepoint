package dev.sievepoint.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.sievepoint.domain.RuleResult.Status;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DeciderTest {

    /** Decides about the first payment of a customer. */
    private static Decision decide(Payment payment, Ruleset ruleset) {
        return ((Verdict.Decided) new Decider(new HeapMemory()).decide(payment, ruleset)).decision();
    }

    private static Rule over(String id, long cents, int points) {
        return new Rule(id, 1, points, new Condition.Amount(cents));
    }

    private static Ruleset live(Rule... rules) {
        return new Ruleset(7, Limits.DEFAULT, List.of(rules));
    }

    @Test
    void anAmountMatchesAboveTheLimitAndNotAtIt() {
        Ruleset ruleset = live(over("amount", 1000, 15));

        assertThat(decide(Payments.of(1000), ruleset).results())
                .containsExactly(new RuleResult("amount", 1, 15, Status.NOT_MATCHED, Map.of("amountCents", "1000")));
        assertThat(decide(Payments.of(1001), ruleset).results())
                .containsExactly(new RuleResult("amount", 1, 15, Status.MATCHED, Map.of("amountCents", "1001")));
    }

    @ParameterizedTest
    @CsvSource({"39, APPROVE", "40, REVIEW", "69, REVIEW", "70, DECLINE", "100, DECLINE"})
    void theScoreDecides(int points, Outcome outcome) {
        Decision decision = decide(Payments.of(2), live(over("amount", 1, points)));

        assertThat(decision.score()).isEqualTo(points);
        assertThat(decision.outcome()).isEqualTo(outcome);
        assertThat(decision.revision()).isEqualTo(7);
    }

    @Test
    void pointsAddUpToAHundredAtMost() {
        Decision decision = decide(Payments.of(2), live(over("a", 1, 60), over("b", 1, 60), over("c", 5, 60)));

        assertThat(decision.score()).isEqualTo(100);
        assertThat(decision.results()).extracting(RuleResult::added).containsExactly(60, 60, 0);
    }

    @Test
    void theOrderOfTheRulesDoesNotMatter() {
        Rule a = over("a", 1, 10);
        Rule b = over("b", 1, 20);

        assertThat(decide(Payments.of(2), live(b, a))).isEqualTo(decide(Payments.of(2), live(a, b)));
    }

    @Test
    void onlyOneVersionOfARuleIsLive() {
        assertThatThrownBy(() -> live(over("a", 1, 10), over("a", 2, 10))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aShadowSaysWhatWouldHaveBeenAndChangesNothing() {
        Rule live = new Rule("amount", 1, 45, new Condition.Amount(100));
        Rule candidate = new Rule("amount", 2, 80, new Condition.Amount(200));
        Rule newcomer = new Rule("other", 1, 30, new Condition.Amount(50));
        Ruleset plain = new Ruleset(7, Limits.DEFAULT, List.of(live));
        Ruleset watched = new Ruleset(7, Limits.DEFAULT, List.of(live), List.of(candidate, newcomer));

        Decision decision = decide(Payments.of(150), watched);

        assertThat(decision.outcome()).isEqualTo(Outcome.REVIEW);
        assertThat(decision.score()).isEqualTo(45);
        assertThat(decision.results()).isEqualTo(decide(Payments.of(150), plain).results());
        // The candidate takes the place of the live version, and the newcomer joins it.
        assertThat(decision.shadows()).extracting(Shadow::score).containsExactly(0, 75);
        assertThat(decision.shadows()).extracting(Shadow::outcome).containsExactly(Outcome.APPROVE, Outcome.DECLINE);
    }

    @Test
    void aVersionIsLiveOrInShadow() {
        Rule rule = new Rule("amount", 1, 45, new Condition.Amount(100));
        assertThatThrownBy(() -> new Ruleset(1, Limits.DEFAULT, List.of(rule), List.of(rule)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
