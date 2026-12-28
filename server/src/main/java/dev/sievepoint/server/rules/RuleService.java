package dev.sievepoint.server.rules;

import dev.sievepoint.domain.Limits;
import dev.sievepoint.domain.Rule;
import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.schemas.Conditions;
import dev.sievepoint.schemas.Conditions.Kind;
import dev.sievepoint.server.rules.RuleStore.RevisionRow;
import dev.sievepoint.server.rules.RuleStore.RuleRow;
import dev.sievepoint.server.rules.RuleStore.VersionRow;
import dev.sievepoint.server.web.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Changes of the rules. Each takes the revision that the caller has seen, and fails if there is a newer one. */
@Service
class RuleService {

    static final int MOST_VERSIONS = 1_000;
    static final int MOST_RULES = 500;

    record Live(RevisionRow revision, Ruleset ruleset) {}

    record Described(RuleRow rule, List<VersionRow> versions, RuleHistory history) {}

    private final RuleStore store;

    RuleService(RuleStore store) {
        this.store = store;
    }

    /** Gives an empty installation the rules that it begins with. */
    @Transactional
    void begin() {
        store.lockChanges();
        if (store.newest().isPresent()) {
            return;
        }
        Ruleset initial = Ruleset.initial();
        for (Rule rule : initial.rules()) {
            store.addRule(rule.id(), Conditions.kind(rule.condition()), "");
            store.addVersion(rule, "The version of an empty installation", "Sievepoint");
        }
        store.addRevision(initial, Action.BEGIN, null, "Sievepoint");
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Live live() {
        RevisionRow newest = store.newest().orElseThrow();
        return new Live(newest, store.ruleset(newest));
    }

    @Transactional(readOnly = true)
    List<RevisionRow> revisions(@Nullable Long before, int limit) {
        return store.revisions(before, limit);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    List<Described> all() {
        return store.rules().stream().map(this::describe).toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Described one(String id) {
        return describe(existing(id));
    }

    private Described describe(RuleRow rule) {
        return new Described(rule, store.versions(rule.id()), store.history(rule.id()));
    }

    private RuleRow existing(String id) {
        return store.rule(id).orElseThrow(() -> ApiException.notFound("rule", id));
    }

    @Transactional
    void createRule(
            String id,
            Kind kind,
            String description,
            int points,
            Map<String, String> parameters,
            String note,
            String by) {
        store.lockChanges();
        if (store.rule(id).isPresent()) {
            throw conflict("rule_exists", "There is a rule %s already. Add a version to it.".formatted(id));
        }
        if (store.rules().size() >= MOST_RULES) {
            throw conflict("too_many_rules", "There can be at most %d rules.".formatted(MOST_RULES));
        }
        Rule rule = valid(() -> new Rule(id, 1, points, Conditions.of(kind.name(), parameters)));
        store.addRule(id, kind, description);
        store.addVersion(rule, note, by);
    }

    /** Adds a version that is not live yet, and returns its number. */
    @Transactional
    int addVersion(String id, int points, Map<String, String> parameters, String note, String by) {
        store.lockChanges();
        Kind kind = existing(id).kind();
        int version = store.versions(id).getFirst().rule().version() + 1;
        if (version > MOST_VERSIONS) {
            throw conflict("too_many_versions", "A rule can have at most %d versions.".formatted(MOST_VERSIONS));
        }
        store.addVersion(valid(() -> new Rule(id, version, points, Conditions.of(kind.name(), parameters))), note, by);
        return version;
    }

    @Transactional
    void activate(String id, int version, long seen, String by) {
        Ruleset live = lockAt(seen);
        existing(id);
        Rule rule = version(id, version);
        if (live.rules().contains(rule)) {
            throw conflict("already_live", "Version %d of %s is live already.".formatted(version, id));
        }
        change(live, id, rule, Action.ACTIVATE, by);
    }

    /** Goes back to the version that was live before. */
    @Transactional
    int rollBack(String id, long seen, String by) {
        Ruleset live = lockAt(seen);
        existing(id);
        OptionalInt before = store.history(id).before();
        if (before.isEmpty()) {
            throw conflict("nothing_before", "No other version of %s was live before this one.".formatted(id));
        }
        change(live, id, version(id, before.getAsInt()), Action.ROLL_BACK, by);
        return before.getAsInt();
    }

    @Transactional
    void retire(String id, long seen, String by) {
        Ruleset live = lockAt(seen);
        existing(id);
        if (live.rules().stream().noneMatch(rule -> rule.id().equals(id))) {
            throw conflict("not_live", "No version of %s is live.".formatted(id));
        }
        change(live, id, null, Action.RETIRE, by);
    }

    @Transactional
    void limit(int review, int decline, long seen, String by) {
        Ruleset live = lockAt(seen);
        Limits limits = valid(() -> new Limits(review, decline));
        store.addRevision(new Ruleset(live.revision() + 1, limits, live.rules()), Action.LIMITS, null, by);
    }

    /** The live set, which cannot change until the end of the transaction. */
    private Ruleset lockAt(long seen) {
        store.lockChanges();
        RevisionRow newest = store.newest().orElseThrow();
        if (newest.revision() != seen) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "rules_changed",
                    "%s changed the rules in the meantime. Look at them again.".formatted(newest.createdBy()),
                    Map.of("revision", newest.revision()));
        }
        return store.ruleset(newest);
    }

    private Rule version(String id, int version) {
        return store.versions(id).stream()
                .map(VersionRow::rule)
                .filter(rule -> rule.version() == version)
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("version of " + id, version));
    }

    private void change(Ruleset live, String id, @Nullable Rule replacement, Action action, String by) {
        List<Rule> rules = new ArrayList<>(live.rules());
        rules.removeIf(rule -> rule.id().equals(id));
        if (replacement != null) {
            rules.add(replacement);
        }
        store.addRevision(valid(() -> new Ruleset(live.revision() + 1, live.limits(), rules)), action, id, by);
    }

    /** The domain checks the numbers. Its messages are made for people who write rules. */
    private static <T> T valid(Supplier<T> rule) {
        try {
            return rule.get();
        } catch (NumberFormatException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_rule", "Parameters are whole numbers.");
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_rule", String.valueOf(e.getMessage()));
        }
    }

    private static ApiException conflict(String code, String detail) {
        return new ApiException(HttpStatus.CONFLICT, code, detail);
    }
}
