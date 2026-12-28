package dev.sievepoint.domain;

import static java.util.Comparator.comparing;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What is known about a customer beyond the last day.
 *
 * @param begin the earliest time at which the customer paid, as far as we know
 * @param newest the latest time at which the customer paid
 * @param devices the devices that were used last
 * @param days how much was spent on each of the last days, in UTC
 */
public record Profile(
        Instant begin, Instant newest, SortedMap<String, Device> devices, SortedMap<LocalDate, Day> days) {

    static final int USUAL_DAYS = 30;
    static final int MOST_DEVICES = 50;

    /** When a device was used for the first and for the last time. */
    public record Device(Instant first, Instant last) {

        private Device and(Device other) {
            return new Device(
                    first.isBefore(other.first) ? first : other.first, last.isAfter(other.last) ? last : other.last);
        }
    }

    /** The payments of a day. */
    public record Day(long payments, long cents) {

        private static final Day NONE = new Day(0, 0);

        Day and(Day other) {
            return new Day(payments + other.payments, cents + other.cents);
        }
    }

    public Profile {
        devices = Collections.unmodifiableSortedMap(new TreeMap<>(devices));
        days = Collections.unmodifiableSortedMap(new TreeMap<>(days));
    }

    static Profile of(Payment first) {
        return new Profile(first.at(), first.at(), Collections.emptySortedMap(), Collections.emptySortedMap())
                .with(first);
    }

    /** The profile after a payment. Within the grace period the order of payments makes no difference. */
    Profile with(Payment payment) {
        Instant earliest = payment.at().isBefore(begin) ? payment.at() : begin;
        Instant latest = payment.at().isAfter(newest) ? payment.at() : newest;

        SortedMap<String, Device> allDevices = new TreeMap<>(devices);
        allDevices.merge(payment.device(), new Device(payment.at(), payment.at()), Device::and);
        while (allDevices.size() > MOST_DEVICES) {
            allDevices.remove(Collections.min(
                            allDevices.entrySet(),
                            comparing((Map.Entry<String, Device> device) ->
                                            device.getValue().last())
                                    .thenComparing(Map.Entry::getKey))
                    .getKey());
        }

        SortedMap<LocalDate, Day> allDays = new TreeMap<>(days);
        allDays.merge(dayOf(payment.at()), new Day(1, payment.amountCents()), Day::and);
        // One day more than is asked for: a late payment can belong to the day before.
        LocalDate oldest = dayOf(latest).minusDays(USUAL_DAYS + 1L);
        allDays.headMap(oldest).clear();
        return new Profile(earliest, latest, allDevices, allDays);
    }

    /** Full days only, so that the answer does not depend on the hour or on the payment itself. */
    Day usualBefore(Instant at) {
        LocalDate day = dayOf(at);
        Collection<Day> before = days.subMap(day.minusDays(USUAL_DAYS), day).values();
        return before.stream().reduce(Day.NONE, Day::and);
    }

    private static LocalDate dayOf(Instant at) {
        return LocalDate.ofInstant(at, ZoneOffset.UTC);
    }
}
