package dev.sievepoint.domain;

import static dev.sievepoint.domain.Payments.BERLIN;
import static dev.sievepoint.domain.Payments.LISBON;
import static dev.sievepoint.domain.Payments.NOON;
import static dev.sievepoint.domain.Payments.at;
import static dev.sievepoint.domain.Payments.in;
import static dev.sievepoint.domain.Payments.over;
import static dev.sievepoint.domain.Payments.with;
import static org.assertj.core.api.Assertions.assertThat;

import dev.sievepoint.domain.Condition.Velocity.Measure;
import dev.sievepoint.domain.RuleResult.Status;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class HistoryTest {

    private static final Condition FIVE_IN_TEN_MINUTES =
            new Condition.Velocity(Measure.COUNT, 5, Duration.ofMinutes(10));
    private static final Condition FAST = new Condition.Travel(900, 100);
    private static final Condition UNUSUAL = new Condition.Spending(500, 3);

    private final HeapMemory memory = new HeapMemory();

    private Verdict send(Condition condition, Payment payment) {
        Rule rule = new Rule("rule", 1, 10, condition);
        return new Decider(memory).decide(payment, new Ruleset(1, Limits.DEFAULT, List.of(rule)));
    }

    private RuleResult ask(Condition condition, Payment payment) {
        return decide(condition, payment).results().getFirst();
    }

    private Decision decide(Condition condition, Payment payment) {
        return ((Verdict.Decided) send(condition, payment)).decision();
    }

    @Test
    void veryManyPaymentsDoNotOverflow() {
        Payment first = at(Duration.ZERO);
        Profile profile = Profile.of(first);
        LocalDate yesterday = LocalDate.ofInstant(first.at(), ZoneOffset.UTC).minusDays(1);
        // Ten million payments of one euro.
        memory.save(
                first.customer(),
                new Profile(
                        profile.begin(),
                        profile.newest(),
                        profile.devices(),
                        new TreeMap<>(Map.of(yesterday, new Profile.Day(10_000_000, 1_000_000_000)))));
        Payment large = new Payment(
                "TXN-LARGE",
                first.customer(),
                first.card(),
                10_000_000_000L,
                first.currency(),
                first.at().plusSeconds(1),
                first.place(),
                first.device(),
                first.merchant());

        RuleResult result = ask(UNUSUAL, large);
        assertThat(result.status()).isEqualTo(Status.MATCHED);
        assertThat(result.facts()).containsEntry("percent", "10000000000");
    }

    @Test
    void theFifthPaymentInTenMinutesMatches() {
        List<Status> answers = IntStream.range(0, 6)
                .mapToObj(minute ->
                        ask(FIVE_IN_TEN_MINUTES, at(Duration.ofMinutes(minute))).status())
                .toList();

        assertThat(answers)
                .containsExactly(
                        Status.NOT_MATCHED,
                        Status.NOT_MATCHED,
                        Status.NOT_MATCHED,
                        Status.NOT_MATCHED,
                        Status.MATCHED,
                        Status.MATCHED);
    }

    @Test
    void aPaymentLeavesTheWindowAfterExactlyItsLength() {
        ask(FIVE_IN_TEN_MINUTES, at(Duration.ZERO));

        assertThat(ask(FIVE_IN_TEN_MINUTES, at(Duration.ofMinutes(10).minusMillis(1)))
                        .facts())
                .containsEntry("payments", "2");
        assertThat(ask(FIVE_IN_TEN_MINUTES, at(Duration.ofMinutes(10))).facts()).containsEntry("payments", "2");
    }

    @Test
    void theSumOfAWindowCountsAsWell() {
        Condition sum = new Condition.Velocity(Measure.SUM_CENTS, 25_00, Duration.ofHours(24));

        assertThat(ask(sum, at(Duration.ZERO)).matched()).isFalse();
        assertThat(ask(sum, at(Duration.ofHours(1))).matched()).isFalse();
        RuleResult third = ask(sum, at(Duration.ofHours(2)));
        assertThat(third.matched()).isTrue();
        assertThat(third.facts()).containsEntry("sumCents", "3000").containsEntry("payments", "3");
    }

    @Test
    void nobodyIsInLisbonAnHourAfterBerlin() {
        assertThat(ask(FAST, at(Duration.ZERO)).facts()).containsEntry("whyNot", "NO_EARLIER_PAYMENT");

        RuleResult result = ask(FAST, in(LISBON, at(Duration.ofMinutes(88))));

        assertThat(result.matched()).isTrue();
        assertThat(result.facts()).containsEntry("fromCity", "Berlin").containsEntry("seconds", "5280");
        assertThat(Long.parseLong(result.facts().get("kmh"))).isBetween(1570L, 1585L);
    }

    @Test
    void aFlightIsNotSuspicious() {
        ask(FAST, at(Duration.ZERO));
        assertThat(ask(FAST, in(LISBON, at(Duration.ofHours(4)))).status()).isEqualTo(Status.NOT_MATCHED);
    }

    @Test
    void shortWaysDoNotCountHoweverFast() {
        Place potsdam = new Place("Potsdam", "DE", 52.3906, 13.0645);
        ask(FAST, at(Duration.ZERO));
        RuleResult result = ask(FAST, in(potsdam, at(Duration.ofSeconds(1))));

        assertThat(Long.parseLong(result.facts().get("kmh"))).isGreaterThan(900);
        assertThat(result.matched()).isFalse();
    }

    @Test
    void theLastPlaceIsKnownHoweverLongAgoItWas() {
        ask(FAST, at(Duration.ZERO));
        assertThat(ask(FAST, in(LISBON, at(Duration.ofDays(400)))).facts()).containsEntry("fromCity", "Berlin");
    }

    @Test
    void aLatePaymentIsComparedWithTheOneBeforeItAndNotWithTheNewest() {
        ask(FAST, at(Duration.ZERO));
        ask(FAST, in(LISBON, at(Duration.ofHours(30))));

        Decision late = decide(FAST, in(LISBON, at(Duration.ofHours(30).minusMinutes(4))));

        assertThat(late.lateness()).isEqualTo(Lateness.LATE);
        assertThat(late.results().getFirst().facts()).containsEntry("fromCity", "Berlin");
    }

    @Test
    void aDeviceIsNewForAWhile() {
        Condition device = new Condition.NewDevice(Duration.ofMinutes(10));
        assertThat(ask(device, at(Duration.ZERO)).status()).isEqualTo(Status.NOT_APPLICABLE);
        // The first one of the customer is not suspicious, however young it is.
        assertThat(ask(device, at(Duration.ofMinutes(1))).status()).isEqualTo(Status.NOT_MATCHED);
        assertThat(ask(device, with("DEV-2", at(Duration.ofMinutes(2)))).status())
                .isEqualTo(Status.MATCHED);
        RuleResult last = ask(device, with("DEV-2", at(Duration.ofMinutes(12))));
        assertThat(last.status()).isEqualTo(Status.MATCHED);
        assertThat(last.facts())
                .containsEntry("firstSeen", NOON.plusSeconds(120).toString())
                .containsEntry("knownSeconds", "600");
        assertThat(ask(device, with("DEV-2", at(Duration.ofMinutes(12).plusMillis(1))))
                        .status())
                .isEqualTo(Status.NOT_MATCHED);
    }

    @Test
    void aLatePaymentDoesNotKnowTheDeviceOfAYoungerOne() {
        Condition device = new Condition.NewDevice(Duration.ZERO);
        ask(device, at(Duration.ZERO));
        ask(device, with("DEV-2", at(Duration.ofMinutes(3))));

        assertThat(ask(device, with("DEV-2", at(Duration.ofMinutes(2)))).matched())
                .isTrue();
        // Before everything that is known, nothing is new.
        assertThat(ask(device, with("DEV-3", at(Duration.ofMinutes(-1)))).status())
                .isEqualTo(Status.NOT_APPLICABLE);
    }

    @Test
    void usualIsTheMeanOfTheThirtyDaysBefore() {
        // Too old, then three that count, then one of the same day.
        ask(UNUSUAL, over(999_00, at(Duration.ofDays(-31))));
        ask(UNUSUAL, over(10_00, at(Duration.ofDays(-30))));
        ask(UNUSUAL, over(20_00, at(Duration.ofDays(-2))));
        assertThat(ask(UNUSUAL, over(500_00, at(Duration.ofDays(-2).plusHours(1))))
                        .facts())
                .containsEntry("whyNot", "TOO_FEW_PAYMENTS");
        ask(UNUSUAL, over(1, at(Duration.ofHours(-1))));

        RuleResult result = ask(UNUSUAL, over(884_00, at(Duration.ZERO)));

        assertThat(result.facts()).containsEntry("payments", "3").containsEntry("usualCents", "17666");
        assertThat(result.facts()).containsEntry("percent", "500");
        assertThat(result.matched()).isTrue();
    }

    @Test
    void aPaymentThatComesTwiceIsDecidedOnce() {
        Payment payment = at(Duration.ZERO);
        assertThat(send(FIVE_IN_TEN_MINUTES, payment)).isInstanceOf(Verdict.Decided.class);
        assertThat(send(FIVE_IN_TEN_MINUTES, payment)).isInstanceOf(Verdict.Repeated.class);

        assertThat(ask(FIVE_IN_TEN_MINUTES, at(Duration.ofMinutes(1))).facts()).containsEntry("payments", "2");
    }

    @Test
    void theSameIdWithAnotherAmountIsAConflict() {
        send(FIVE_IN_TEN_MINUTES, at(Duration.ZERO));
        assertThat(send(FIVE_IN_TEN_MINUTES, over(1, at(Duration.ZERO)))).isInstanceOf(Verdict.Conflicting.class);
    }

    @Test
    void afterTheGracePeriodAPersonDecidesAndTheHistoryStays() {
        ask(FIVE_IN_TEN_MINUTES, at(Duration.ZERO));
        Payment old = in(BERLIN, at(Duration.ofMinutes(-5).minusMillis(1)));

        Decision decision = decide(FIVE_IN_TEN_MINUTES, old);

        assertThat(decision.lateness()).isEqualTo(Lateness.TOO_LATE);
        assertThat(decision.outcome()).isEqualTo(Outcome.REVIEW);
        assertThat(decision.score()).isZero();
        assertThat(decision.results().getFirst().facts()).containsEntry("whyNot", "TOO_LATE");
        assertThat(send(FIVE_IN_TEN_MINUTES, old)).isInstanceOf(Verdict.Repeated.class);
        assertThat(ask(FIVE_IN_TEN_MINUTES, at(Duration.ofMinutes(1))).facts()).containsEntry("payments", "2");
    }

    @Test
    void atTheEndOfTheGracePeriodAPaymentStillCounts() {
        ask(FIVE_IN_TEN_MINUTES, at(Duration.ZERO));
        assertThat(decide(FIVE_IN_TEN_MINUTES, at(Duration.ofMinutes(-5))).lateness())
                .isEqualTo(Lateness.LATE);
        assertThat(ask(FIVE_IN_TEN_MINUTES, at(Duration.ofMinutes(1))).facts()).containsEntry("payments", "3");
    }

    @Test
    void tooLateStillAsksWhatNeedsNoHistory() {
        Condition amount = new Condition.Amount(5_00);
        ask(amount, at(Duration.ZERO));
        assertThat(ask(amount, at(Duration.ofHours(-1))).matched()).isTrue();
    }

    @Test
    void whatIsRepeatedAtOnceIsKnownHoweverLateItCame() {
        send(FAST, at(Duration.ofDays(3)));
        Payment old = at(Duration.ZERO);
        assertThat(decide(FAST, old).lateness()).isEqualTo(Lateness.TOO_LATE);
        assertThat(send(FAST, old)).isInstanceOf(Verdict.Repeated.class);

        // Also if the customer paid in the meantime, but not forever.
        send(FAST, at(Duration.ofDays(3).plusHours(20)));
        assertThat(send(FAST, old)).isInstanceOf(Verdict.Repeated.class);
        send(FAST, at(Duration.ofDays(5)));
        assertThat(send(FAST, old)).isInstanceOf(Verdict.Decided.class);
    }

    @Test
    void anotherCardDeviceOrMerchantIsAConflict() {
        Payment first = at(Duration.ZERO);
        send(FAST, first);
        assertThat(send(FAST, with("DEV-9", first))).isInstanceOf(Verdict.Conflicting.class);
        assertThat(send(
                        FAST,
                        new Payment(
                                first.id(),
                                first.customer(),
                                "CRD-9",
                                first.amountCents(),
                                first.currency(),
                                first.at(),
                                first.place(),
                                first.device(),
                                first.merchant())))
                .isInstanceOf(Verdict.Conflicting.class);
        assertThat(send(FAST, first)).isInstanceOf(Verdict.Repeated.class);
    }

    @Test
    void aLimitIsComparedExactly() {
        // The mean of these is 100.5 cents, so five times as much is 502.5.
        for (int day = -4; day < 0; day++) {
            ask(UNUSUAL, over(day % 2 == 0 ? 100 : 101, at(Duration.ofDays(day))));
        }
        assertThat(ask(UNUSUAL, over(502, at(Duration.ZERO))).matched()).isFalse();
        assertThat(ask(UNUSUAL, over(503, at(Duration.ofSeconds(1)))).matched()).isTrue();
    }

    @Test
    void aLittleTooFastIsTooFast() {
        long metres = BERLIN.metresTo(LISBON);
        // 900 km/h are 0.25 metres in a millisecond.
        ask(FAST, at(Duration.ZERO));
        assertThat(ask(FAST, in(LISBON, at(Duration.ofMillis(metres * 4)))).matched())
                .isFalse();
        ask(FAST, in(BERLIN, at(Duration.ofDays(1))));
        assertThat(ask(FAST, in(LISBON, at(Duration.ofDays(1).plusMillis(metres * 4 - 1))))
                        .matched())
                .isTrue();
    }

    @Test
    void manyNewDevicesDoNotHideThatThereWasAPaymentBefore() {
        Condition device = new Condition.NewDevice(Duration.ofHours(1));
        ask(device, at(Duration.ZERO));
        for (int number = 0; number < Profile.MOST_DEVICES; number++) {
            ask(device, with("DEV-X" + number, at(Duration.ofSeconds(120 + number))));
        }
        assertThat(ask(device, with("DEV-Y", at(Duration.ofSeconds(60)))).status())
                .isEqualTo(Status.MATCHED);
    }

    @Test
    void theHeapSortsIdsLikeTheDisk() {
        // As UTF-16 the first one is the greater one, and as UTF-8 the second.
        for (String id : List.of("\uffee", "\ud83d\ude00")) {
            memory.remember("CUS-1", new PastPayment(id, NOON, 1, BERLIN, 0, true, NOON));
        }
        assertThat(memory.lastUntil("CUS-1", NOON).orElseThrow().id()).isEqualTo("\ud83d\ude00");
        assertThat(memory.between("CUS-1", NOON.minusMillis(1), NOON))
                .extracting(PastPayment::id)
                .containsExactly("\uffee", "\ud83d\ude00");
    }
}
