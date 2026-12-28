package dev.sievepoint.generator;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/** Makes payments of invented customers: first a part of the past, then in real time. */
public final class GeneratorApplication {

    private GeneratorApplication() {}

    public static void main(String[] args) throws IOException, InterruptedException {
        Settings settings = new Settings(System.getenv());
        if (args.length == 1 && args[0].equals("audit")) {
            System.exit(Audit.run(settings) ? 0 : 1);
        }
        if (args.length == 1 && args[0].equals("load")) {
            System.exit(Load.run(settings) ? 0 : 1);
        }
        play(settings);
    }

    /**
     * Sends what the topic does not have yet and goes on in real time. After a restart these are the payments of the
     * time in which the generator was away, and never the past again.
     */
    private static void play(Settings settings) throws IOException, InterruptedException {
        Past before = Past.read(settings);
        // Later than everything that an earlier run has sent.
        Instant now = Instant.now();
        // Customers sleep during the first hours of a day. Real time begins at noon, or nothing would happen for a
        // while.
        Instant start =
                now.truncatedTo(ChronoUnit.SECONDS).minus(settings.history()).minus(Duration.ofHours(12));
        Scenario fresh = new Scenario(
                settings.seed(), settings.customers(), settings.paymentsPerDay(), settings.fraudShare(), true, start);
        Optional<Scenario> known = before.continues(fresh, now);
        boolean strange = !before.isEmpty() && known.isEmpty();
        Simulation simulation = new Simulation(known.orElse(fresh));
        try (TransactionWriter writer = new TransactionWriter(settings)) {
            Past.Skip skip = before.new Skip();
            Arrival arrival = simulation.next();
            long there = 0;
            long sent = 0;
            for (; arrival.at().isBefore(now); arrival = simulation.next()) {
                if (strange || (known.isPresent() && skip.isThere(arrival))) {
                    there++;
                } else {
                    writer.send(arrival);
                    sent++;
                }
            }
            writer.flush();
            if (strange) {
                System.out.println("The topic has payments of somebody else or of other settings. No past was added.");
            } else if (known.isPresent()) {
                System.out.printf("%d records were already there. Sent %d records up to %s%n", there, sent, now);
            } else {
                System.out.printf("Sent %d records from %s to %s%n", sent, start, now);
            }
            while (settings.live()) {
                Duration wait = Duration.between(Instant.now(), arrival.at());
                if (wait.isPositive()) {
                    Thread.sleep(wait);
                }
                writer.send(arrival);
                writer.flush();
                arrival = simulation.next();
            }
        }
    }
}
