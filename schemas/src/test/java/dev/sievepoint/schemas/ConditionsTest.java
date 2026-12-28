package dev.sievepoint.schemas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.sievepoint.domain.Condition;
import dev.sievepoint.domain.Limits;
import dev.sievepoint.domain.Rule;
import dev.sievepoint.domain.Ruleset;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConditionsTest {

    @Test
    void rulesComeBackAsTheyWere() {
        Ruleset ruleset = new Ruleset(
                7,
                new Limits(30, 90),
                List.of(
                        new Rule("a", 3, 1, new Condition.Amount(5)),
                        new Rule(
                                "b",
                                1,
                                2,
                                new Condition.Velocity(
                                        Condition.Velocity.Measure.SUM_CENTS, 900, Duration.ofSeconds(61))),
                        new Rule("c", 1, 3, new Condition.Travel(800, 50)),
                        new Rule("d", 1, 4, new Condition.NewDevice(Duration.ofMinutes(9))),
                        new Rule("e", 1, 5, new Condition.Spending(250, 9)),
                        new Rule("f", 1, 6, new Condition.SharedDevice(7, Duration.ofHours(3)))),
                List.of(new Rule("a", 4, 1, new Condition.Amount(6))));

        assertThat(Wire.fromWire(Wire.toWire(ruleset))).isEqualTo(ruleset);
    }

    @Test
    void whatIsMissingUnknownOrOutOfRangeIsRefused() {
        assertThatThrownBy(() -> Conditions.of("AMOUNT", Map.of())).hasMessage("overCents is missing");
        assertThatThrownBy(() -> Conditions.of("AMOUNT", Map.of("overCents", "0")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Conditions.of("AMOUNT", Map.of("overCents", "1", "overKmh", "1")))
                .hasMessageContaining("no others");
        assertThatThrownBy(() -> Conditions.of("HOROSCOPE", Map.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
