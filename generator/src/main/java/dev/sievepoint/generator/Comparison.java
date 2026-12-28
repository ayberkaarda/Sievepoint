package dev.sievepoint.generator;

import dev.sievepoint.domain.Grace;
import dev.sievepoint.domain.Payment;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Compares records of the topic of payments with the decisions and the dead letters about them. First everything that
 * went in, in the order of each partition, then what came out.
 *
 * <p>A payment is known by its customer, its ID and its time. The same payment again gets nothing, and another one with
 * the same three gets a dead letter. What has to come out is worked out here from the input alone.
 *
 * <p>One thing cannot be known from the outside. The engine promises to recognise a payment for {@link Grace#KEPT}, and
 * after that it forgets it when it has a reason to. If one comes again so late, both a second decision and none are
 * right, and this class accepts both.
 */
final class Comparison {

    private static final int EXAMPLES = 5;

    private record Key(String customer, String id, Instant at) {

        private static Key of(Payment payment) {
            return new Key(payment.customer(), payment.id(), payment.at());
        }
    }

    private static final class Expected {

        private final Payment payment;
        /** Up to when the customer had paid. The engine counts from there until it forgets the payment. */
        private final Instant known;

        private final boolean required;
        private int most = 1;
        private int decided;

        private Expected(Payment payment, Instant known, boolean required) {
            this.payment = payment;
            this.known = known;
            this.required = required;
        }

        private boolean mayBeForgotten() {
            return most > 1;
        }
    }

    private static final class ExpectedLetter {

        private final String reason;
        private final byte[] key;
        private final byte[] value;
        private final boolean required;
        private int found;

        private ExpectedLetter(String reason, byte[] key, byte[] value, boolean required) {
            this.reason = reason;
            this.key = key;
            this.value = value;
            this.required = required;
        }
    }

    /**
     * What was found.
     *
     * @param payments how many need a decision
     * @param unexpected decisions about payments that nobody sent, or that were sent with other values
     * @param refused how many records need a dead letter
     * @param letters the ones about these records, by reason
     * @param wrongLetters the ones with another reason or other bytes than the record
     * @param unexpectedLetters the ones about records that are payments, or about nothing
     * @param examples some of what is wrong
     */
    record Result(
            long payments,
            long missing,
            long repeated,
            long unexpected,
            long refused,
            Map<String, Integer> letters,
            long missingLetters,
            long repeatedLetters,
            long wrongLetters,
            long unexpectedLetters,
            List<String> examples) {

        boolean isRight() {
            return payments > 0
                    && missing + repeated + unexpected == 0
                    && missingLetters + repeatedLetters + wrongLetters + unexpectedLetters == 0;
        }
    }

    private final Map<Key, Expected> payments = new HashMap<>();
    private final Map<String, Instant> newest = new HashMap<>();
    private final Map<String, ExpectedLetter> letters = new HashMap<>();
    private final Map<String, Integer> found = new TreeMap<>();
    private final List<String> examples = new ArrayList<>();
    private long unexpected;
    private long wrongLetters;
    private long unexpectedLetters;

    /**
     * A record that is a payment.
     *
     * @param origin the place of the record, as the dead letters write it
     * @param required whether the engine has read it for sure. Otherwise it may be decided or not
     */
    void payment(Payment payment, String origin, byte[] key, byte[] value, boolean required) {
        Instant last = newest.getOrDefault(payment.customer(), payment.at());
        Expected before = payments.get(Key.of(payment));
        if (before == null) {
            boolean tooLate = payment.at().isBefore(last.minus(Grace.PERIOD));
            payments.put(Key.of(payment), new Expected(payment, tooLate ? last : payment.at(), required));
            newest.put(payment.customer(), payment.at().isAfter(last) ? payment.at() : last);
        } else if (before.mayBeForgotten() || before.known.isBefore(last.minus(Grace.KEPT))) {
            before.most++;
            letters.put(origin, new ExpectedLetter(Audit.CONFLICT, key, value, false));
        } else if (!before.payment.equals(payment)) {
            letters.put(origin, new ExpectedLetter(Audit.CONFLICT, key, value, required));
        }
    }

    /** A record that is not a payment. */
    void refused(String reason, String origin, byte[] key, byte[] value, boolean required) {
        letters.put(origin, new ExpectedLetter(reason, key, value, required));
    }

    void decision(Payment payment) {
        Expected expected = payments.get(Key.of(payment));
        if (expected == null || (!expected.mayBeForgotten() && !expected.payment.equals(payment))) {
            unexpected++;
            example("unexpected decision about " + payment);
            return;
        }
        expected.decided++;
    }

    void letter(String origin, String reason, byte[] key, byte[] value) {
        ExpectedLetter expected = letters.get(origin);
        if (expected == null) {
            unexpectedLetters++;
            example("unexpected dead letter about " + origin + ", " + reason);
            return;
        }
        expected.found++;
        if (expected.required) {
            found.merge(reason, 1, Integer::sum);
        }
        if (!expected.reason.equals(reason)
                || !Arrays.equals(expected.key, key)
                || !Arrays.equals(expected.value, value)) {
            wrongLetters++;
            example("dead letter about " + origin + " with another reason or other bytes, " + reason);
        }
    }

    Result result() {
        long missing = 0;
        long repeated = 0;
        long required = 0;
        for (Expected expected : payments.values()) {
            required += expected.required ? 1 : 0;
            if (expected.required && expected.decided == 0) {
                missing++;
                example("no decision about " + expected.payment);
            }
            if (expected.decided > expected.most) {
                repeated++;
                example(expected.decided + " decisions about " + expected.payment);
            }
        }
        long missingLetters = 0;
        long repeatedLetters = 0;
        long refused = 0;
        for (Map.Entry<String, ExpectedLetter> entry : letters.entrySet()) {
            ExpectedLetter letter = entry.getValue();
            refused += letter.required ? 1 : 0;
            if (letter.required && letter.found == 0) {
                missingLetters++;
                example("no dead letter about " + entry.getKey() + ", " + letter.reason);
            }
            if (letter.found > 1) {
                repeatedLetters++;
                example(letter.found + " dead letters about " + entry.getKey());
            }
        }
        return new Result(
                required,
                missing,
                repeated,
                unexpected,
                refused,
                found,
                missingLetters,
                repeatedLetters,
                wrongLetters,
                unexpectedLetters,
                List.copyOf(examples));
    }

    private void example(String text) {
        if (examples.size() < EXAMPLES) {
            examples.add(text);
        }
    }
}
