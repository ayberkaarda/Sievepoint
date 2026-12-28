package dev.sievepoint.generator;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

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
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        // Customers sleep during the first hours of a day. Real time begins at noon, or nothing would happen for a
        // while.
        Instant start = now.minus(settings.history()).minus(Duration.ofHours(12));
        Simulation simulation = new Simulation(new Scenario(
                settings.seed(), settings.customers(), settings.paymentsPerDay(), settings.fraudShare(), true, start));
        try (TransactionWriter writer = new TransactionWriter(settings)) {
            Arrival arrival = simulation.next();
            long sent = 0;
            while (arrival.at().isBefore(now)) {
                writer.send(arrival);
                sent++;
                arrival = simulation.next();
            }
            writer.flush();
            System.out.printf("Sent %d records from %s to %s%n", sent, start, now);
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
