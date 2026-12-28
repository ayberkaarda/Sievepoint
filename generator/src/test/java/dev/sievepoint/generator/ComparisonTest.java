package dev.sievepoint.generator;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Place;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ComparisonTest {

    private static final Instant NOON = Instant.parse("2026-03-01T12:00:00Z");
    private static final Place BERLIN = new Place("Berlin", "DE", 52.5200, 13.4050);
    private static final Payment PAYMENT = payment("CUS-1", "TXN-1", NOON, 10_00);

    private final Comparison comparison = new Comparison();
    private int offset;

    private static Payment payment(String customer, String id, Instant at, long cents) {
        return new Payment(id, customer, "CRD-1", cents, "EUR", at, BERLIN, "DEV-1", "MER-1");
    }

    private static byte[] bytes(String text) {
        return text.getBytes(UTF_8);
    }

    private String sent(Payment payment, boolean required) {
        String origin = "transactions-0@" + offset++;
        comparison.payment(payment, origin, bytes(payment.customer()), bytes(origin), required);
        return origin;
    }

    private String broken(String value) {
        String origin = "transactions-0@" + offset++;
        comparison.refused("MALFORMED", origin, bytes("CUS-1"), bytes(value), true);
        return origin;
    }

    private void decided(Payment payment) {
        comparison.decision(payment);
    }

    @Test
    void oneDecisionForEachPaymentIsRight() {
        sent(PAYMENT, true);
        sent(PAYMENT, true);
        decided(PAYMENT);

        assertThat(comparison.result().isRight()).isTrue();
        assertThat(comparison.result().payments()).isEqualTo(1);
    }

    @Test
    void nothingAtAllIsNotRight() {
        assertThat(comparison.result().isRight()).isFalse();
    }

    @Test
    void twoCustomersMayUseTheSameId() {
        Payment other = payment("CUS-2", "TXN-1", NOON, 10_00);
        sent(PAYMENT, true);
        sent(other, true);
        decided(PAYMENT);
        assertThat(comparison.result().missing()).isEqualTo(1);

        decided(other);
        assertThat(comparison.result().isRight()).isTrue();
    }

    @Test
    void theSameIdAtAnotherTimeIsAnotherPayment() {
        Payment later = payment("CUS-1", "TXN-1", NOON.plusSeconds(1), 10_00);
        sent(PAYMENT, true);
        sent(later, true);
        decided(PAYMENT);
        decided(PAYMENT);

        assertThat(comparison.result().missing()).isEqualTo(1);
        assertThat(comparison.result().repeated()).isEqualTo(1);
    }

    @Test
    void aDecisionAboutNothingOrWithOtherValuesIsUnexpected() {
        sent(PAYMENT, true);
        decided(PAYMENT);
        decided(payment("CUS-1", "TXN-2", NOON, 10_00));
        decided(payment("CUS-1", "TXN-1", NOON, 11_00));

        assertThat(comparison.result().unexpected()).isEqualTo(2);
        assertThat(comparison.result().isRight()).isFalse();
    }

    @Test
    void aNewerPaymentMayBeDecidedOrNotButNotTwice() {
        Payment newer = payment("CUS-1", "TXN-2", NOON.plusSeconds(1), 10_00);
        sent(PAYMENT, true);
        decided(PAYMENT);
        sent(newer, false);
        assertThat(comparison.result().isRight()).isTrue();
        decided(newer);
        assertThat(comparison.result().isRight()).isTrue();
        assertThat(comparison.result().payments()).isEqualTo(1);
        decided(newer);
        assertThat(comparison.result().repeated()).isEqualTo(1);
    }

    @Test
    void anotherPaymentWithTheSameIdAndTimeNeedsALetter() {
        sent(PAYMENT, true);
        decided(PAYMENT);
        String origin = sent(payment("CUS-1", "TXN-1", NOON, 11_00), true);
        assertThat(comparison.result().missingLetters()).isEqualTo(1);

        comparison.letter(origin, "CONFLICT", bytes("CUS-1"), bytes(origin));
        assertThat(comparison.result().isRight()).isTrue();
        assertThat(comparison.result().letters()).isEqualTo(Map.of("CONFLICT", 1));
    }

    /** The counts are equal, and still one record is lost. */
    @Test
    void oneLetterTwiceDoesNotMakeUpForAMissingOne() {
        sent(PAYMENT, true);
        decided(PAYMENT);
        String first = broken("a");
        broken("b");
        comparison.letter(first, "MALFORMED", bytes("CUS-1"), bytes("a"));
        comparison.letter(first, "MALFORMED", bytes("CUS-1"), bytes("a"));

        Comparison.Result result = comparison.result();
        assertThat(result.refused()).isEqualTo(2);
        assertThat(result.missingLetters()).isEqualTo(1);
        assertThat(result.repeatedLetters()).isEqualTo(1);
        assertThat(result.isRight()).isFalse();
        assertThat(result.examples()).hasSize(2);
    }

    @Test
    void aLetterHasTheReasonAndTheBytesOfItsRecord() {
        comparison.letter(broken("a"), "INVALID", bytes("CUS-1"), bytes("a"));
        comparison.letter(broken("b"), "MALFORMED", bytes("CUS-1"), bytes("c"));
        comparison.letter(broken("d"), "MALFORMED", null, bytes("d"));
        comparison.letter(broken("e"), "MALFORMED", bytes("CUS-1"), bytes("e"));

        assertThat(comparison.result().wrongLetters()).isEqualTo(3);
    }

    @Test
    void aLetterAboutAPaymentIsUnexpected() {
        String origin = sent(PAYMENT, true);
        comparison.letter(origin, "MALFORMED", bytes("CUS-1"), bytes(origin));

        assertThat(comparison.result().unexpectedLetters()).isEqualTo(1);
    }

    @Test
    void afterADayTheSamePaymentMayBeDecidedAgainOrNot() {
        Payment later = payment("CUS-1", "TXN-2", NOON.plus(Duration.ofHours(25)), 10_00);
        sent(PAYMENT, true);
        sent(later, true);
        sent(PAYMENT, true);
        decided(PAYMENT);
        decided(later);
        assertThat(comparison.result().isRight()).isTrue();
        decided(PAYMENT);
        assertThat(comparison.result().isRight()).isTrue();
        decided(PAYMENT);
        assertThat(comparison.result().repeated()).isEqualTo(1);
    }

    /** The engine keeps such a payment for a day after the time at which the customer had arrived. */
    @Test
    void aPaymentThatCameTooLateIsRecognisedHoweverOldItIs() {
        Payment old = payment("CUS-1", "TXN-0", NOON.minus(Duration.ofDays(3)), 10_00);
        sent(PAYMENT, true);
        sent(old, true);
        sent(old, true);
        decided(PAYMENT);
        decided(old);
        assertThat(comparison.result().isRight()).isTrue();
        decided(old);
        assertThat(comparison.result().repeated()).isEqualTo(1);
    }
}
