package dev.sievepoint.server.web;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.StreamReadFeature;

@Configuration(proxyBeanMethods = false)
class JsonConfiguration {

    @Bean
    JsonMapperBuilderCustomizer exactJson() {
        return builder -> builder
                // A request that names a field twice is ambiguous. Refuse it instead of picking one.
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION);
    }
}
