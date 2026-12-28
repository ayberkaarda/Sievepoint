package dev.sievepoint.engine;

import org.apache.kafka.streams.errors.StreamsUncaughtExceptionHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What stops a thread is something around us, for example the registry, because broken records are put aside. A new
 * thread begins with the last commit, so nothing is lost, and it tries until it works.
 */
final class Restart implements StreamsUncaughtExceptionHandler {

    private static final long PAUSE_MILLIS = 1000;
    private static final Logger log = LoggerFactory.getLogger(Restart.class);

    @Override
    public StreamThreadExceptionResponse handle(Throwable problem) {
        log.error("A thread of the engine stopped, another one takes its place", problem);
        try {
            Thread.sleep(PAUSE_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return StreamThreadExceptionResponse.REPLACE_THREAD;
    }
}
