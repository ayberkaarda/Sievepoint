package dev.sievepoint.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/** The HTTP API for rules and decisions. With the argument {@code migrate} it only prepares the database. */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class ServerApplication {

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("migrate")) {
            Migration.run(System.getenv()).ifPresent(ServerApplication::show);
            return;
        }
        SpringApplication.run(ServerApplication.class, args);
    }

    @SuppressWarnings("SystemOut") // For the person who installs it. A log would keep the secret.
    private static void show(String key) {
        System.out.println("The first key, shown only now: " + key);
    }
}
