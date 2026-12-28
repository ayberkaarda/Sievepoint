package dev.sievepoint.server.rules;

import static dev.sievepoint.server.rules.Action.ACTIVATE;
import static dev.sievepoint.server.rules.Action.BEGIN;
import static dev.sievepoint.server.rules.Action.RETIRE;
import static dev.sievepoint.server.rules.Action.ROLL_BACK;
import static org.assertj.core.api.Assertions.assertThat;

import dev.sievepoint.server.rules.RuleHistory.Change;
import dev.sievepoint.server.rules.RuleHistory.Period;
import dev.sievepoint.server.rules.RuleHistory.Status;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuleHistoryTest {

    private final List<Change> changes = new ArrayList<>();

    private RuleHistory then(Action action, Integer version) {
        changes.add(new Change(day(changes.size() + 1), action, version));
        return RuleHistory.of(changes);
    }

    private static Instant day(int number) {
        return Instant.parse("2026-03-%02dT12:00:00Z".formatted(number));
    }

    @Test
    void aRuleThatWasNeverLiveOnlyHasDrafts() {
        RuleHistory history = RuleHistory.of(List.of());
        assertThat(history.live()).isEmpty();
        assertThat(history.before()).isEmpty();
        assertThat(history.status(1)).isEqualTo(Status.DRAFT);
    }

    @Test
    void theNextVersionReplacesTheOneBefore() {
        then(BEGIN, 1);
        RuleHistory history = then(ACTIVATE, 2);

        assertThat(history.live()).hasValue(2);
        assertThat(history.before()).hasValue(1);
        assertThat(history.status(1)).isEqualTo(Status.RETIRED);
        assertThat(history.status(2)).isEqualTo(Status.LIVE);
        assertThat(history.periods(1)).containsExactly(new Period(1, day(1), day(2), ACTIVATE));
    }

    @Test
    void goingBackTwiceGoesBackTwoVersions() {
        then(BEGIN, 1);
        then(ACTIVATE, 2);
        then(ACTIVATE, 3);
        RuleHistory once = then(ROLL_BACK, 2);
        assertThat(once.status(3)).isEqualTo(Status.ROLLED_BACK);
        assertThat(once.before()).hasValue(1);

        RuleHistory twice = then(ROLL_BACK, 1);
        assertThat(twice.before()).isEmpty();
        assertThat(twice.status(1)).isEqualTo(Status.LIVE);
        assertThat(twice.status(2)).isEqualTo(Status.ROLLED_BACK);
        assertThat(twice.periods(1)).hasSize(2);
    }

    @Test
    void aVersionThatWasRolledBackCanBecomeLiveAgain() {
        then(BEGIN, 1);
        then(ACTIVATE, 2);
        then(ROLL_BACK, 1);
        RuleHistory history = then(ACTIVATE, 2);

        assertThat(history.status(2)).isEqualTo(Status.LIVE);
        assertThat(history.before()).hasValue(1);
    }

    @Test
    void nobodyGoesBackToARuleThatWasTakenOut() {
        then(BEGIN, 1);
        assertThat(then(RETIRE, null).live()).isEmpty();
        RuleHistory history = then(ACTIVATE, 2);

        assertThat(history.before()).isEmpty();
        assertThat(history.status(1)).isEqualTo(Status.RETIRED);
        assertThat(history.periods(1)).containsExactly(new Period(1, day(1), day(2), RETIRE));
    }
}
