package dev.sievepoint.server.rules;

import dev.sievepoint.domain.Rule;
import dev.sievepoint.domain.Ruleset;
import dev.sievepoint.server.rules.RuleStore.VersionRow;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What other parts of the server may ask about rules. */
@Component
public class RuleBook {

    private final RuleStore store;

    RuleBook(RuleStore store) {
        this.store = store;
    }

    /** The rules as they were in a revision. */
    @Transactional(readOnly = true)
    public Optional<Ruleset> revision(long revision) {
        return store.revisions(revision + 1, 1).stream()
                .filter(row -> row.revision() == revision)
                .findFirst()
                .map(store::ruleset);
    }

    @Transactional(readOnly = true)
    public Optional<Rule> version(String rule, int version) {
        return store.versions(rule).stream()
                .map(VersionRow::rule)
                .filter(candidate -> candidate.version() == version)
                .findFirst();
    }
}
