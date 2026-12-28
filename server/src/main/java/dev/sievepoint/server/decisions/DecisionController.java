package dev.sievepoint.server.decisions;

import dev.sievepoint.server.decisions.DecisionStore.DecisionView;
import dev.sievepoint.server.decisions.DecisionStore.Position;
import dev.sievepoint.server.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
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
        List<DecisionView> rows = store.of(customer, after == null ? null : position(after), PAGE + 1);
        List<DecisionView> page = rows.subList(0, Math.min(PAGE, rows.size()));
        return new DecisionsView(page, rows.size() > PAGE ? cursor(page.getLast()) : null);
    }

    private static String cursor(DecisionView last) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString((last.occurredAt() + " " + last.transactionId()).getBytes(StandardCharsets.UTF_8));
    }

    private static Position position(String cursor) {
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(" ", 2);
            return new Position(Instant.parse(parts[0]), parts[1]);
        } catch (IllegalArgumentException | DateTimeException | ArrayIndexOutOfBoundsException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_cursor", "This is not a cursor of this list.");
        }
    }
}
