package dev.sievepoint.server.cases;

import dev.sievepoint.server.access.Caller;
import dev.sievepoint.server.cases.CaseService.Details;
import dev.sievepoint.server.cases.CaseService.Page;
import dev.sievepoint.server.cases.CaseStore.AlertView;
import dev.sievepoint.server.cases.CaseStore.CaseAction;
import dev.sievepoint.server.cases.CaseStore.CaseEvent;
import dev.sievepoint.server.cases.CaseStore.CaseItem;
import dev.sievepoint.server.cases.CaseStore.Position;
import dev.sievepoint.server.cases.CaseStore.State;
import dev.sievepoint.server.cases.CaseStore.Verdict;
import dev.sievepoint.server.web.Cursor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The queue of the people who look for fraud. The payment itself is at {@code /v1/decisions}. */
@RestController
@RequestMapping("/v1/cases")
class CaseController {

    private static final int PAGE = 50;

    /** @param version the one that the caller has seen. If there is a newer one nothing changes */
    record MarkRequest(@NotNull Verdict verdict, @Min(0) int version) {}

    record UndoRequest(@Min(0) int version) {}

    /**
     * @param open how many cases have no mark
     * @param next pass this on as {@code after} to get older ones
     */
    record CasesView(
            long open, List<CaseItem> items, @Nullable String next) {}

    record CaseView(
            String transactionId,
            @Nullable Verdict verdict,
            @Nullable String markedBy,
            @Nullable Instant markedAt,
            int version,
            List<AlertView> alerts,
            List<CaseEvent> events) {}

    private final CaseService service;

    CaseController(CaseService service) {
        this.service = service;
    }

    /** Newest payments first. */
    @GetMapping
    CasesView list(
            @RequestParam(defaultValue = "OPEN") State state, @RequestParam(required = false) @Nullable String after) {
        Cursor cursor = after == null ? null : Cursor.parse(after);
        Page page = service.list(state, cursor == null ? null : new Position(cursor.at(), cursor.id()), PAGE + 1);
        List<CaseItem> items =
                page.items().subList(0, Math.min(PAGE, page.items().size()));
        return new CasesView(
                page.open(),
                items,
                page.items().size() > PAGE
                        ? new Cursor(
                                        items.getLast().occurredAt(),
                                        items.getLast().transactionId())
                                .text()
                        : null);
    }

    @GetMapping("/{transactionId}")
    CaseView one(@PathVariable String transactionId) {
        Details details = service.one(transactionId);
        return new CaseView(
                transactionId,
                details.marking().verdict(),
                details.marking().markedBy(),
                details.marking().markedAt(),
                details.marking().version(),
                details.alerts(),
                details.events());
    }

    @PostMapping("/{transactionId}/mark")
    CaseView mark(
            @AuthenticationPrincipal Caller caller,
            @PathVariable String transactionId,
            @Valid @RequestBody MarkRequest request) {
        CaseAction action = switch (request.verdict()) {
            case FRAUD -> CaseAction.FRAUD;
            case LEGITIMATE -> CaseAction.LEGITIMATE;
        };
        service.change(transactionId, action, request.version(), caller.name());
        return one(transactionId);
    }

    @PostMapping("/{transactionId}/undo")
    CaseView undo(
            @AuthenticationPrincipal Caller caller,
            @PathVariable String transactionId,
            @Valid @RequestBody UndoRequest request) {
        service.change(transactionId, CaseAction.UNDO, request.version(), caller.name());
        return one(transactionId);
    }
}
