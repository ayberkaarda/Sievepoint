package dev.sievepoint.server.replay;

import dev.sievepoint.domain.Condition;
import dev.sievepoint.domain.Rule;
import dev.sievepoint.server.access.Caller;
import dev.sievepoint.server.replay.ReplayStore.ReplayRow;
import dev.sievepoint.server.rules.RuleBook;
import dev.sievepoint.server.web.ApiException;
import dev.sievepoint.server.web.Times;
import jakarta.validation.Valid;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Decides again about payments of the past, to prove that nothing changed or to see what a version would have done. */
@RestController
@RequestMapping("/v1/replays")
class ReplayController {

    private static final int MOST_WAITING = 10;
    private static final int PAGE = 20;

    /**
     * All of it can be left out. Then every payment is decided again with the rules that it had.
     *
     * @param ruleId together with a version: what would have happened with it in place of the live one
     * @param from only counts what was paid since then
     * @param until only counts what was paid before
     */
    record ReplayRequest(
            @Nullable String ruleId,
            @Nullable Integer version,
            @Nullable Instant from,
            @Nullable Instant until) {}

    record Replays(List<ReplayRow> items) {}

    private final ReplayStore store;
    private final RuleBook rules;

    ReplayController(ReplayStore store, RuleBook rules) {
        this.store = store;
        this.rules = rules;
    }

    /** Puts a replay in the queue. */
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    ReplayRow start(@AuthenticationPrincipal Caller caller, @Valid @RequestBody ReplayRequest request) {
        if ((request.ruleId() == null) != (request.version() == null)) {
            throw invalid("A rule needs a version, and a version needs a rule.");
        }
        Instant from = micros(request.from());
        Instant until = micros(request.until());
        if (from != null && until != null && !from.isBefore(until)) {
            throw invalid("The beginning must be before the end.");
        }
        if (request.ruleId() != null && request.version() != null) {
            Rule rule = rules.version(request.ruleId(), request.version())
                    .orElseThrow(() -> ApiException.notFound("version of " + request.ruleId(), request.version()));
            if (rule.condition() instanceof Condition.SharedDevice) {
                throw invalid("A rule about shared devices is never part of a decision.");
            }
        }
        long id = store.add(request.ruleId(), request.version(), from, until, caller.name(), MOST_WAITING)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.CONFLICT,
                        "too_many_replays",
                        "There are enough replays in the queue. Wait for one."));
        return one(id);
    }

    /** As exact as the database is, or two times that differ here could be the same there. */
    private static @Nullable Instant micros(@Nullable Instant at) {
        if (at != null && !Times.isPossible(at)) {
            throw invalid("A time must be in the years 1 to 9999.");
        }
        return at == null ? null : at.truncatedTo(ChronoUnit.MICROS);
    }

    @GetMapping("/{id}")
    ReplayRow one(@PathVariable long id) {
        return store.find(id).orElseThrow(() -> ApiException.notFound("replay", id));
    }

    /** The newest ones. */
    @GetMapping
    Replays list() {
        return new Replays(store.newest(PAGE));
    }

    private static ApiException invalid(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, "invalid_replay", detail);
    }
}
