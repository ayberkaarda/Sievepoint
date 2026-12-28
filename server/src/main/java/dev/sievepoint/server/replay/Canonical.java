package dev.sievepoint.server.replay;

import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.RuleResult;
import dev.sievepoint.schemas.ShadowResult;
import dev.sievepoint.schemas.Transaction;
import java.util.TreeMap;

/**
 * A decision as a text that is the same for equal decisions, in contrast to its bytes: Avro writes maps in any order.
 * Only the time at which it was decided is left out.
 */
final class Canonical {

    private Canonical() {}

    static String text(Decision decision) {
        Transaction payment = decision.getTransaction();
        StringBuilder text = new StringBuilder(400);
        // No value has a line break in it: payments with control characters are refused.
        line(text, payment.getId());
        line(text, payment.getCustomerId());
        line(text, payment.getCardId());
        line(text, payment.getAmountCents());
        line(text, payment.getCurrency());
        line(text, payment.getOccurredAt());
        line(text, payment.getCity());
        line(text, payment.getCountry());
        line(text, payment.getLatitude());
        line(text, payment.getLongitude());
        line(text, payment.getDeviceId());
        line(text, payment.getMerchantId());
        line(text, decision.getReceivedAt());
        line(text, decision.getLateness());
        line(text, decision.getOutcome());
        line(text, decision.getScore());
        line(text, decision.getRevision());
        decision.getResults().forEach(result -> add(text, result));
        for (ShadowResult shadow : decision.getShadows()) {
            line(text, "shadow");
            add(text, shadow.getResult());
            line(text, shadow.getScore());
            line(text, shadow.getOutcome());
        }
        return text.append('\n').toString();
    }

    private static void add(StringBuilder text, RuleResult result) {
        line(text, result.getRuleId());
        line(text, result.getVersion());
        line(text, result.getPoints());
        line(text, result.getStatus());
        line(text, result.getFacts().size());
        new TreeMap<>(result.getFacts()).forEach((name, value) -> {
            line(text, name);
            line(text, value);
        });
    }

    private static void line(StringBuilder text, Object value) {
        text.append(value).append('\n');
    }
}
