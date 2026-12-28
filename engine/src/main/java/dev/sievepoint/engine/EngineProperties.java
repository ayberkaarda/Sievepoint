package dev.sievepoint.engine;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param standbys how many other instances keep a copy of the state, so that one of them can take over at once
 * @param commit how often results become visible; until then a decision waits
 */
@ConfigurationProperties("sievepoint")
record EngineProperties(
        String kafka,
        String registry,
        String stateDirectory,
        int threads,
        int standbys,
        int replication,
        Duration commit) {}
