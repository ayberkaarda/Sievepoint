package dev.sievepoint.server.decisions;

import dev.sievepoint.server.decisions.DecisionStore.DecisionView;
import dev.sievepoint.server.decisions.DecisionStore.Position;
import dev.sievepoint.server.web.ApiException;
import dev.sievepoint.server.web.Cursor;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What was decided and why. */
@RestController
@RequestMapping("/v1/decisions")
class DecisionController {

    private static final int PAGE = 50;

    /** @param next pass this on as {@code after} to get older ones */
    record DecisionsView(List<DecisionView> items, @Nullable String next) {}

    private final DecisionStore store;

    DecisionController(DecisionStore store) {
        this.store = store;
    }

    @GetMapping("/{transactionId}")
    DecisionView one(@PathVariable String transactionId) {
        return store.find(transactionId).orElseThrow(() -> ApiException.notFound("decision about", transactionId));
    }

    /** The payments of a customer, newest first. */
    @GetMapping
    DecisionsView of(@RequestParam String customer, @RequestParam(required = false) @Nullable String after) {
        Cursor cursor = after == null ? null : Cursor.parse(after);
        List<DecisionView> rows =
                store.of(customer, cursor == null ? null : new Position(cursor.at(), cursor.id()), PAGE + 1);
        List<DecisionView> page = rows.subList(0, Math.min(PAGE, rows.size()));
        return new DecisionsView(
                page,
                rows.size() > PAGE
                        ? new Cursor(page.getLast().occurredAt(), page.getLast().transactionId()).text()
                        : null);
    }
}
