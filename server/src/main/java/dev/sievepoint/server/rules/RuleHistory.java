package dev.sievepoint.server.rules;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;

/** When which version of one rule was live, worked out from the revisions. */
final class RuleHistory {

    /** What became of a version. */
    enum Status {
        /** It was never live. */
        DRAFT,
        /** It is asked about every payment and decides nothing. */
        SHADOW,
        LIVE,
        /** It was live, and somebody went back to the version before it. */
        ROLLED_BACK,
        /** It was live until another version replaced it or the rule was taken out. */
        RETIRED
    }

    /** One time in which a version was live. The end is missing as long as it is. */
    record Period(
            int version,
            Instant from,
            @Nullable Instant until,
            @Nullable Action endedBy) {}

    /** The version that is live from a revision on, or null if the rule is not in the set. */
    record Change(Instant at, Action action, @Nullable Integer version) {}

    private final List<Period> periods = new ArrayList<>();
    /** The live version on top, and below it the ones to which one can go back. */
    private final Deque<Integer> stack = new ArrayDeque<>();

    /** @param changes the revisions in which the version of this rule is another one than before, oldest first */
    static RuleHistory of(List<Change> changes) {
        RuleHistory history = new RuleHistory();
        changes.forEach(history::add);
        return history;
    }

    private void add(Change change) {
        if (!stack.isEmpty()) {
            Period open = periods.removeLast();
            periods.add(new Period(open.version(), open.from(), change.at(), change.action()));
        }
        Integer version = change.version();
        if (version == null) {
            // Going back must not bring back what was taken out on purpose.
            stack.clear();
            return;
        }
        if (change.action() == Action.ROLL_BACK) {
            stack.pop();
        } else {
            stack.push(version);
        }
        periods.add(new Period(version, change.at(), null, null));
    }

    OptionalInt live() {
        return stack.isEmpty() ? OptionalInt.empty() : OptionalInt.of(stack.element());
    }

    /** The version that was live before this one and was not itself rolled back. */
    OptionalInt before() {
        return stack.stream().skip(1).mapToInt(Integer::intValue).findFirst();
    }

    Status status(int version) {
        Optional<Period> last = periods(version).stream().reduce((_, later) -> later);
        if (last.isEmpty()) {
            return Status.DRAFT;
        }
        if (last.get().until() == null) {
            return Status.LIVE;
        }
        return Objects.equals(last.get().endedBy(), Action.ROLL_BACK) ? Status.ROLLED_BACK : Status.RETIRED;
    }

    /** Oldest first. */
    List<Period> periods(int version) {
        return periods.stream().filter(period -> period.version() == version).toList();
    }
}
