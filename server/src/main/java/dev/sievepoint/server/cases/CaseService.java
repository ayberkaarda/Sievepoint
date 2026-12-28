package dev.sievepoint.server.cases;

import dev.sievepoint.schemas.Alert;
import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.Outcome;
import dev.sievepoint.server.cases.CaseStore.AlertView;
import dev.sievepoint.server.cases.CaseStore.CaseAction;
import dev.sievepoint.server.cases.CaseStore.CaseEvent;
import dev.sievepoint.server.cases.CaseStore.CaseItem;
import dev.sievepoint.server.cases.CaseStore.Marking;
import dev.sievepoint.server.cases.CaseStore.Position;
import dev.sievepoint.server.cases.CaseStore.State;
import dev.sievepoint.server.web.ApiException;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Payments that a person should look at, and what they said about them. */
@Service
public class CaseService {

    record Page(long open, List<CaseItem> items) {}

    record Details(Marking marking, List<AlertView> alerts, List<CaseEvent> events) {}

    private final CaseStore store;
    private final int fromScore;

    CaseService(CaseStore store, @Value("${sievepoint.cases.from-score}") int fromScore, MeterRegistry meters) {
        this.store = store;
        this.fromScore = fromScore;
        Gauge.builder("sievepoint.cases.open", store, CaseStore::open)
                .description("Cases that nobody has marked")
                .register(meters);
    }

    /** Opens a case for each payment that was not approved, and for approved ones that are near enough to the limit. */
    @Transactional
    public void open(List<Decision> decisions) {
        List<Decision> suspicious = decisions.stream()
                .filter(decision -> decision.getOutcome() != Outcome.APPROVE || decision.getScore() >= fromScore)
                .toList();
        if (!suspicious.isEmpty()) {
            store.open(suspicious);
        }
    }

    @Transactional
    void alert(List<Alert> alerts) {
        store.add(alerts);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page list(State state, @Nullable Position after, int limit) {
        return new Page(store.open(), store.list(state, after, limit));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Details one(String transaction) {
        Marking marking = store.find(transaction).orElseThrow(() -> missing(transaction));
        return new Details(marking, store.alerts(transaction), store.events(transaction));
    }

    /** @param seen the version of the case that the caller has seen */
    @Transactional
    void change(String transaction, CaseAction action, int seen, String by) {
        Marking now = store.lock(transaction).orElseThrow(() -> missing(transaction));
        if (now.version() != seen) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "case_changed",
                    "Somebody changed the case in the meantime. Look at it again.",
                    Map.of("version", now.version()));
        }
        if ((now.verdict() == null) == (action == CaseAction.UNDO)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    now.verdict() == null ? "not_marked" : "already_marked",
                    now.verdict() == null ? "The case has no mark." : "The case has a mark. Undo it first.");
        }
        store.change(transaction, seen + 1, action, by);
    }

    private static ApiException missing(String transaction) {
        return ApiException.notFound("case about", transaction);
    }
}
