package dev.sievepoint.server.decisions;

import dev.sievepoint.server.decisions.DecisionStore.DecisionView;
import dev.sievepoint.server.decisions.DecisionStore.ResultView;
import dev.sievepoint.server.decisions.DecisionStore.ShadowView;
import dev.sievepoint.server.decisions.ShadowStore.Count;
import dev.sievepoint.server.decisions.ShadowStore.Matches;
import dev.sievepoint.server.decisions.ShadowStore.Pair;
import dev.sievepoint.server.decisions.ShadowStore.Transition;
import dev.sievepoint.server.web.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What would have been different with a version that was in shadow. */
@RestController
class ComparisonController {

    private static final int EXAMPLES = 3;

    /**
     * A payment that only one of the two versions matched.
     *
     * @param facts what the version that matched looked at
     * @param fraud what kind of fraud it was, or null as far as anybody knows
     */
    record ExampleView(
            String transactionId,
            Instant occurredAt,
            long amountCents,
            String city,
            boolean onlyCandidate,
            Map<String, String> facts,
            int liveScore,
            int score,
            String liveOutcome,
            String outcome,
            @Nullable String fraud) {}

    /**
     * @param live the version that decided meanwhile, or null if the rule was not live
     * @param payments all payments that both versions were asked about
     * @param transitions outcomes that would have been others
     */
    record ComparisonView(
            String ruleId,
            int candidate,
            @Nullable Integer live,
            long payments,
            Count both,
            Count onlyLive,
            Count onlyCandidate,
            Count neither,
            List<Transition> transitions,
            List<ExampleView> examples) {}

    private final ShadowStore shadows;
    private final DecisionStore decisions;

    ComparisonController(ShadowStore shadows, DecisionStore decisions) {
        this.shadows = shadows;
        this.decisions = decisions;
    }

    /**
     * Compares a version with the live one that it ran beside.
     *
     * @param live the version that it is compared with, or 0 for none. Without it: the one that it ran beside last
     */
    @GetMapping("/v1/rules/{id}/versions/{version}/comparison")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ComparisonView compare(
            @PathVariable String id,
            @PathVariable int version,
            @RequestParam(required = false) @Nullable Integer live) {
        Pair pair = shadows.newestPair(id, version, live)
                .orElseThrow(() -> ApiException.notFound("time in shadow for version of " + id, version));
        List<Long> revisions = shadows.revisions(id, pair);
        Count total = shadows.total(revisions);
        Matches matches = shadows.matches(id, pair, revisions);
        List<String> examples = shadows.examples(id, pair, revisions, EXAMPLES);
        Map<String, String> patterns = shadows.patterns(examples);
        return new ComparisonView(
                id,
                version,
                pair.live(),
                total.payments(),
                matches.both(),
                matches.onlyLive(),
                matches.onlyCandidate(),
                neither(total, matches),
                shadows.transitions(id, pair, revisions),
                examples.stream()
                        .map(transaction -> decisions.find(transaction).orElseThrow())
                        .map(decision -> example(decision, id, version, patterns.get(decision.transactionId())))
                        .toList());
    }

    private static Count neither(Count total, Matches matches) {
        List<Count> matched = List.of(matches.both(), matches.onlyLive(), matches.onlyCandidate());
        return new Count(
                total.payments() - matched.stream().mapToLong(Count::payments).sum(),
                total.fraud() - matched.stream().mapToLong(Count::fraud).sum());
    }

    private static ExampleView example(DecisionView decision, String rule, int version, @Nullable String fraud) {
        ShadowView shadow = decision.shadows().stream()
                .filter(candidate -> candidate.result().ruleId().equals(rule)
                        && candidate.result().version() == version)
                .findFirst()
                .orElseThrow();
        boolean onlyCandidate = shadow.result().status().equals("MATCHED");
        ResultView matched = Stream.concat(decision.results().stream(), Stream.of(shadow.result()))
                .filter(result ->
                        result.ruleId().equals(rule) && result.status().equals("MATCHED"))
                .findFirst()
                .orElseThrow();
        return new ExampleView(
                decision.transactionId(),
                decision.occurredAt(),
                decision.amountCents(),
                decision.city(),
                onlyCandidate,
                matched.facts(),
                decision.score(),
                shadow.score(),
                decision.outcome(),
                shadow.outcome(),
                fraud);
    }
}
