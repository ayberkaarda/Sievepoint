package dev.sievepoint.server.kafka;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration(proxyBeanMethods = false)
class ListenerConfiguration {

    /**
     * Tries again until it works. The engine wrote these messages, so one that cannot be stored is a fault of this
     * program or an outage. Skipping it would hide a payment from the people who look for fraud.
     */
    @Bean
    CommonErrorHandler tryAgainForever() {
        ExponentialBackOff wait = new ExponentialBackOff(500, 2);
        wait.setMaxInterval(10_000);
        return new DefaultErrorHandler(wait);
    }
}
