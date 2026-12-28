package dev.sievepoint.generator;

import dev.sievepoint.domain.Payment;
import dev.sievepoint.domain.Place;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.regex.Matcher;

/**
 * Invented customers with habits: a city, one or two devices and a usual amount. What a customer does on a day depends
 * on the seed, the customer and the day, and on nothing else.
 */
final class Customers {

    static final Duration DAY = Duration.ofDays(1);
    private static final List<Pattern> PATTERNS = List.of(Pattern.values());

    private static final java.util.regex.Pattern NUMBER =
            java.util.regex.Pattern.compile("TXN-([0-9A-Z]{1,8})-[0-9]{6,}");

    private final Scenario scenario;
    private final String run;

    Customers(Scenario scenario) {
        this.scenario = scenario;
        // Two runs that begin at different times do not use the same numbers.
        run = Long.toString(scenario.start().getEpochSecond(), Character.MAX_RADIX)
                .toUpperCase(Locale.ROOT);
    }

    /** When the run began that made this number, if it is one of ours. */
    static Optional<Instant> start(String id) {
        Matcher matcher = NUMBER.matcher(id);
        return matcher.matches()
                ? Optional.of(Instant.ofEpochSecond(Long.parseLong(matcher.group(1), Character.MAX_RADIX)))
                : Optional.empty();
    }

    /** A payment that does not have its number yet. */
    record Draft(
            int customer,
            Instant at,
            long cents,
            Place place,
            String device,
            String merchant,
            Optional<Pattern> fraud) {}

    /** All payments of a day, in the order in which they are made. */
    List<Draft> day(int day) {
        List<Draft> drafts = new ArrayList<>();
        for (int customer = 0; customer < scenario.customers(); customer++) {
            new Day(customer, day, drafts).play();
        }
        drafts.sort(Comparator.comparing(Draft::at)
                .thenComparingInt(Draft::customer)
                .thenComparingLong(Draft::cents));
        return drafts;
    }

    Payment number(Draft draft, long number) {
        return new Payment(
                "TXN-%s-%06d".formatted(run, number),
                "CUS-%06d".formatted(draft.customer()),
                "CRD-%06d".formatted(draft.customer()),
                draft.cents(),
                Payment.CURRENCY,
                draft.at(),
                draft.place(),
                draft.device(),
                draft.merchant());
    }

    /** What stays the same about a customer. */
    private record Habits(int customer, Place home, double usual, boolean twoDevices, long seed) {}

    private Habits habits(int customer) {
        SplittableRandom random = new SplittableRandom(scenario.seed() * 1_000_003L + customer);
        return new Habits(
                customer,
                Cities.ALL.get(random.nextInt(Cities.ALL.size())),
                // Between about 15 and 150 euros.
                1500 * StrictMath.pow(10, random.nextDouble()),
                random.nextBoolean(),
                random.nextLong());
    }

    private final class Day {

        private final int customer;
        private final Instant midnight;
        private final SplittableRandom random;
        private final List<Draft> drafts;
        private final Place home;
        private final double usual;
        private final boolean twoDevices;

        Day(int customer, int day, List<Draft> drafts) {
            this.customer = customer;
            this.drafts = drafts;
            midnight = scenario.start().plus(DAY.multipliedBy(day));
            Habits habits = habits(customer);
            home = habits.home();
            usual = habits.usual();
            twoDevices = habits.twoDevices();
            random = new SplittableRandom(habits.seed() + day);
        }

        void play() {
            int payments = poisson(scenario.paymentsPerDay());
            for (int i = 0; i < payments; i++) {
                honest();
            }
            if (random.nextDouble() < scenario.fraudShare()) {
                fraud(PATTERNS.get(random.nextInt(PATTERNS.size())));
            }
        }

        /** Mostly in the day time, at home, with an own device. Some honest payments look strange all the same. */
        private void honest() {
            Instant at = midnight.plusMillis(random.nextLong(Duration.ofHours(6).toMillis(), DAY.toMillis()));
            double strange = random.nextDouble();
            String device = device(twoDevices && random.nextInt(4) == 0 ? 1 : 0);
            long cents = amount(1);
            if (strange < 0.002) {
                device = device(2 + random.nextInt(1000));
            } else if (strange < 0.004) {
                cents = amount(8 + random.nextInt(8));
            }
            add(at, cents, home, device, Optional.empty());
        }

        private void fraud(Pattern pattern) {
            Optional<Pattern> label = Optional.of(pattern);
            Instant at =
                    midnight.plusMillis(random.nextLong(Duration.ofHours(23).toMillis()));
            String stranger = "DEV-X%07d".formatted(random.nextInt(10_000_000));
            switch (pattern) {
                case CARD_TESTING -> {
                    int tries = 6 + random.nextInt(7);
                    for (int i = 0; i < tries; i++) {
                        add(
                                at.plusSeconds(20L * i + random.nextInt(15)),
                                50 + random.nextInt(450),
                                home,
                                stranger,
                                label);
                    }
                }
                case IMPOSSIBLE_TRAVEL -> {
                    // The honest payment that somebody elsewhere cannot know of.
                    add(at, amount(1), home, device(0), Optional.empty());
                    Place far = home;
                    while (far.metresTo(home) < 400_000) {
                        far = Cities.ALL.get(random.nextInt(Cities.ALL.size()));
                    }
                    add(at.plusSeconds(120 + random.nextInt(1200)), amount(3), far, stranger, label);
                }
                case ACCOUNT_TAKEOVER -> {
                    int payments = 1 + random.nextInt(2);
                    for (int i = 0; i < payments; i++) {
                        add(
                                at.plusSeconds(400L * i + random.nextInt(200)),
                                amount(8 + random.nextInt(12)),
                                home,
                                stranger,
                                label);
                    }
                }
                case DEVICE_FARM -> {
                    // One device with the cards of many customers. Each payment for itself looks almost honest.
                    int victims = Math.min(scenario.customers(), 5 + random.nextInt(4));
                    int apart = 1 + random.nextInt(Math.max(1, scenario.customers() / victims));
                    for (int i = 0; i < victims; i++) {
                        Habits victim = habits((customer + i * apart) % scenario.customers());
                        add(
                                victim.customer(),
                                at.plusSeconds(420L * i + random.nextInt(300)),
                                Math.max(1, Math.round(victim.usual() * (0.4 + 1.2 * random.nextDouble()))),
                                victim.home(),
                                stranger,
                                label);
                    }
                }
                case SPENDING_SPREE -> {
                    int payments = 5 + random.nextInt(4);
                    for (int i = 0; i < payments; i++) {
                        add(
                                at.plusSeconds(60L * i + random.nextInt(50)),
                                amount(4 + random.nextInt(4)),
                                home,
                                device(0),
                                label);
                    }
                }
            }
        }

        private void add(Instant at, long cents, Place place, String device, Optional<Pattern> label) {
            add(customer, at, cents, place, device, label);
        }

        private void add(int payer, Instant at, long cents, Place place, String device, Optional<Pattern> label) {
            String merchant = "MER-%05d".formatted(random.nextInt(5_000));
            drafts.add(new Draft(payer, at, cents, place, device, merchant, label));
        }

        private String device(int number) {
            return "DEV-%06d-%d".formatted(customer, number);
        }

        /** Around the usual amount, times a factor. */
        private long amount(int factor) {
            return Math.max(1, Math.round(usual * factor * (0.4 + 1.2 * random.nextDouble())));
        }

        private int poisson(double mean) {
            double limit = StrictMath.exp(-mean);
            double product = random.nextDouble();
            int count = 0;
            while (product > limit) {
                product *= random.nextDouble();
                count++;
            }
            return count;
        }
    }
}
