package dev.sievepoint.server.kafka;

import dev.sievepoint.schemas.Schemas;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RegistryConfiguration {

    @Bean(destroyMethod = "close")
    SchemaRegistryClient schemaRegistry(@Value("${sievepoint.registry}") String url) {
        return Schemas.client(url);
    }
}
