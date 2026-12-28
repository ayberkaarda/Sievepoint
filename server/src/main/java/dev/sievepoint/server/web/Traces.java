package dev.sievepoint.server.web;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/** Which requests are measured and traced. */
@Configuration(proxyBeanMethods = false)
class Traces {

    /** Health checks and Prometheus come every few seconds and would bury the requests of companies. */
    @Bean
    ObservationPredicate onlyRequestsOfClients() {
        return (_, context) -> !(context instanceof ServerRequestObservationContext request
                && request.getCarrier() != null
                && request.getCarrier().getRequestURI().startsWith("/actuator"));
    }
}
