package dev.sievepoint.server.replay;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * What a replay found.
 *
 * @param payments the ones that were decided again
 * @param identical whose decision came out the same, with the score, every rule and every value
 * @param different the first few that did not
 * @param digest over all decisions as they were made
 * @param replayDigest the same over the decisions of the replay
 * @param complete whether the topics still had everything from the beginning. If not, the history of some customers was
 *     shorter for the replay than it was for the engine
 * @param comparison only if a version was given
 */
record ReplayReport(
        long payments,
        long identical,
        List<String> different,
        String digest,
        String replayDigest,
        boolean complete,
        @Nullable Comparison comparison) {

    /** Payments, and how many of them were fraud. */
    record Counted(long payments, long fraud) {

        static final Counted NONE = new Counted(0, 0);

        Counted plus(Counted other) {
            return new Counted(payments + other.payments, fraud + other.fraud);
        }
    }

    /**
     * What a version would have done in place of the one that was live.
     *
     * @param outcomes how many payments went from one outcome to another, for example {@code REVIEW>APPROVE}
     */
    record Comparison(
            Counted both, Counted onlyLive, Counted onlyCandidate, Counted neither, Map<String, Long> outcomes) {}
}
