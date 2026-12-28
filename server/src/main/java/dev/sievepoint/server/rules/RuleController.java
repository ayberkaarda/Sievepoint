package dev.sievepoint.server.rules;

import dev.sievepoint.domain.Rule;
import dev.sievepoint.schemas.Conditions;
import dev.sievepoint.schemas.Conditions.Kind;
import dev.sievepoint.server.access.Caller;
import dev.sievepoint.server.rules.RuleHistory.Status;
import dev.sievepoint.server.rules.RuleService.Described;
import dev.sievepoint.server.rules.RuleStore.RevisionRow;
import dev.sievepoint.server.rules.RuleStore.VersionRow;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Rules, their versions, and which of them are live. A change reaches the engines within a second or so. */
@RestController
@RequestMapping("/v1")
class RuleController {

    private static final int PAGE = 50;

    record CreateRuleRequest(
            @NotNull @Pattern(regexp = "[a-z][a-z0-9-]{0,39}")
            String id,

            @NotNull Kind kind,
            @NotNull @Size(max = 500) String description,
            @Min(1) @Max(100) int points,
            @NotNull @Size(max = 10) Map<@NotBlank String, @NotNull String> parameters,
            @NotNull @Size(max = 500) String note) {}

    record AddVersionRequest(
            @Min(1) @Max(100) int points,
            @NotNull @Size(max = 10) Map<@NotBlank String, @NotNull String> parameters,
            @NotNull @Size(max = 500) String note) {}

    /** @param revision the one that the caller has seen. If there is a newer one nothing changes */
    record ChangeRequest(@Min(1) long revision) {}

    record LimitsRequest(@Min(1) long revision, int review, int decline) {}

    record LiveRuleView(String ruleId, int version, int points, Kind kind, Map<String, String> parameters) {}

    record RulesetView(
            long revision,
            int review,
            int decline,
            @Nullable Instant publishedAt,
            List<LiveRuleView> rules,
            List<LiveRuleView> shadows) {}

    record PeriodView(Instant from, @Nullable Instant until) {}

    /**
     * @param periods the times in which it was live
     * @param shadowPeriods the times in which it was in shadow
     */
    record VersionView(
            int version,
            int points,
            Map<String, String> parameters,
            String note,
            String createdBy,
            Instant createdAt,
            Status status,
            List<PeriodView> periods,
            List<PeriodView> shadowPeriods) {}

    /**
     * @param revision the rules as they were when this was read. A change that names it is about nothing else
     * @param rollBackTo the version that a roll back would bring back
     */
    record RuleView(
            long revision,
            String id,
            Kind kind,
            String description,
            @Nullable Integer liveVersion,
            @Nullable Integer shadowVersion,
            @Nullable Integer rollBackTo,
            List<VersionView> versions) {}

    /** @param version the number of the version that was added */
    record AddedView(int version, RuleView rule) {}

    record RulesView(List<RuleView> items) {}

    record RevisionView(
            long revision,
            Action action,
            @Nullable String ruleId,
            int review,
            int decline,
            String createdBy,
            Instant createdAt,
            @Nullable Instant publishedAt) {}

    /** @param before pass this on to get older ones */
    record RevisionsView(List<RevisionView> items, @Nullable Long before) {}

    private final RuleService service;

    RuleController(RuleService service) {
        this.service = service;
    }

    @GetMapping("/ruleset")
    RulesetView live() {
        RuleService.Live live = service.live();
        return new RulesetView(
                live.revision().revision(),
                live.revision().review(),
                live.revision().decline(),
                live.revision().publishedAt(),
                view(live.ruleset().rules()),
                view(live.ruleset().shadows()));
    }

    private static List<LiveRuleView> view(List<Rule> rules) {
        return rules.stream()
                .map(rule -> new LiveRuleView(
                        rule.id(),
                        rule.version(),
                        rule.points(),
                        Conditions.kind(rule.condition()),
                        Conditions.parameters(rule.condition())))
                .toList();
    }

    /** Other scores for review and decline. */
    @PutMapping("/ruleset/limits")
    RulesetView limits(@AuthenticationPrincipal Caller caller, @Valid @RequestBody LimitsRequest request) {
        service.limit(request.review(), request.decline(), request.revision(), caller.name());
        return live();
    }

    /** Who changed what, newest first. */
    @GetMapping("/ruleset/revisions")
    RevisionsView revisions(@RequestParam(required = false) @Nullable Long before) {
        List<RevisionRow> rows = service.revisions(before, PAGE + 1);
        List<RevisionRow> page = rows.subList(0, Math.min(PAGE, rows.size()));
        return new RevisionsView(
                page.stream()
                        .map(row -> new RevisionView(
                                row.revision(),
                                row.action(),
                                row.ruleId(),
                                row.review(),
                                row.decline(),
                                row.createdBy(),
                                row.createdAt(),
                                row.publishedAt()))
                        .toList(),
                rows.size() > PAGE ? page.getLast().revision() : null);
    }

    @GetMapping("/rules")
    RulesView rules() {
        return new RulesView(service.all().stream().map(RuleController::view).toList());
    }

    @GetMapping("/rules/{id}")
    RuleView rule(@PathVariable String id) {
        return view(service.one(id));
    }

    /** Creates a rule with its first version, which is not live yet. */
    @PostMapping("/rules")
    @ResponseStatus(HttpStatus.CREATED)
    RuleView create(@AuthenticationPrincipal Caller caller, @Valid @RequestBody CreateRuleRequest request) {
        service.createRule(
                request.id(),
                request.kind(),
                request.description(),
                request.points(),
                request.parameters(),
                request.note(),
                caller.name());
        return rule(request.id());
    }

    /** Adds a version, which is not live yet. */
    @PostMapping("/rules/{id}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    AddedView addVersion(
            @AuthenticationPrincipal Caller caller,
            @PathVariable String id,
            @Valid @RequestBody AddVersionRequest request) {
        int version = service.addVersion(id, request.points(), request.parameters(), request.note(), caller.name());
        return new AddedView(version, rule(id));
    }

    @PostMapping("/rules/{id}/versions/{version}/activate")
    RuleView activate(
            @AuthenticationPrincipal Caller caller,
            @PathVariable String id,
            @PathVariable int version,
            @Valid @RequestBody ChangeRequest request) {
        service.activate(id, version, request.revision(), caller.name());
        return rule(id);
    }

    /** Asks a version about every payment without letting it decide. */
    @PostMapping("/rules/{id}/versions/{version}/shadow")
    RuleView shadow(
            @AuthenticationPrincipal Caller caller,
            @PathVariable String id,
            @PathVariable int version,
            @Valid @RequestBody ChangeRequest request) {
        service.shadow(id, version, request.revision(), caller.name());
        return rule(id);
    }

    @PostMapping("/rules/{id}/end-shadow")
    RuleView endShadow(
            @AuthenticationPrincipal Caller caller,
            @PathVariable String id,
            @Valid @RequestBody ChangeRequest request) {
        service.endShadow(id, request.revision(), caller.name());
        return rule(id);
    }

    /** Goes back to the version that was live before. */
    @PostMapping("/rules/{id}/roll-back")
    RuleView rollBack(
            @AuthenticationPrincipal Caller caller,
            @PathVariable String id,
            @Valid @RequestBody ChangeRequest request) {
        service.rollBack(id, request.revision(), caller.name());
        return rule(id);
    }

    /** Takes the rule out of the live set. Its versions stay. */
    @PostMapping("/rules/{id}/retire")
    RuleView retire(
            @AuthenticationPrincipal Caller caller,
            @PathVariable String id,
            @Valid @RequestBody ChangeRequest request) {
        service.retire(id, request.revision(), caller.name());
        return rule(id);
    }

    private static RuleView view(Described described) {
        return new RuleView(
                described.revision(),
                described.rule().id(),
                described.rule().kind(),
                described.rule().description(),
                orNull(described.history().live()),
                orNull(described.shadows().live()),
                orNull(described.history().before()),
                described.versions().stream().map(row -> view(row, described)).toList());
    }

    private static @Nullable Integer orNull(OptionalInt value) {
        return value.isPresent() ? value.getAsInt() : null;
    }

    private static VersionView view(VersionRow row, Described described) {
        Rule rule = row.rule();
        boolean inShadow = described.shadows().live().equals(OptionalInt.of(rule.version()));
        return new VersionView(
                rule.version(),
                rule.points(),
                Conditions.parameters(rule.condition()),
                row.note(),
                row.createdBy(),
                row.createdAt(),
                inShadow ? Status.SHADOW : described.history().status(rule.version()),
                view(described.history(), rule.version()),
                view(described.shadows(), rule.version()));
    }

    private static List<PeriodView> view(RuleHistory history, int version) {
        return history.periods(version).stream()
                .map(period -> new PeriodView(period.from(), period.until()))
                .toList();
    }
}
