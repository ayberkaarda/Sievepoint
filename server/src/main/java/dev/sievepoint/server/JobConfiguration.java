package dev.sievepoint.server;

import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Threads for what runs again and again. With virtual threads Spring would run all such jobs on a single one, and one
 * that waits would stop the others.
 */
@Configuration(proxyBeanMethods = false)
class JobConfiguration {

    /** More than there are jobs. */
    private static final int THREADS = 8;

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    ThreadPoolTaskScheduler taskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.poolSize(THREADS)
                .threadNamePrefix("job-")
                // Before the connections to the database and the broker are closed.
                .awaitTermination(true)
                .awaitTerminationPeriod(Duration.ofSeconds(10))
                .build();
    }
}
