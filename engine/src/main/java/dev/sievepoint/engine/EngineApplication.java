package dev.sievepoint.engine;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class EngineApplication {

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("setup")) {
            Setup.run(System.getenv());
            return;
        }
        SpringApplication.run(EngineApplication.class, args);
    }
}
