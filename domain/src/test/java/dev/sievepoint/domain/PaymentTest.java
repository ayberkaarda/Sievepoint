package dev.sievepoint.domain;

import static dev.sievepoint.domain.Payments.BERLIN;
import static dev.sievepoint.domain.Payments.NOON;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PaymentTest {

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MIN_VALUE, Long.MAX_VALUE})
    void refusesAmountsThatCannotBe(long cents) {
        assertThatThrownBy(() -> Payments.of(cents)).isInstanceOf(InvalidPayment.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "two\nlines"})
    void refusesIdsThatNobodyCanRead(String id) {
        assertThatThrownBy(() -> new Payment(id, "CUS-1", "CRD-1", 1, "EUR", NOON, BERLIN, "DEV-1", "MER-1"))
                .isInstanceOf(InvalidPayment.class);
    }

    @Test
    void refusesOtherCurrencies() {
        assertThatThrownBy(() -> new Payment("TXN-1", "CUS-1", "CRD-1", 1, "USD", NOON, BERLIN, "DEV-1", "MER-1"))
                .hasMessageContaining("EUR");
    }

    @Test
    void refusesTheFutureButAllowsForClocksThatDiffer() {
        Payment payment = Payments.of(1);

        assertThatCode(() -> payment.requirePast(NOON.minusSeconds(60))).doesNotThrowAnyException();
        assertThatThrownBy(() -> payment.requirePast(NOON.minusSeconds(60).minusMillis(1)))
                .isInstanceOf(InvalidPayment.class);
    }
}
