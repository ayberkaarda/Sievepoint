package dev.sievepoint.domain;

/**
 * The scores at which a payment is no longer approved.
 *
 * @param review the lowest score that a person has to look at
 * @param decline the lowest score that is declined
 */
public record Limits(int review, int decline) {

    public static final int HIGHEST_SCORE = 100;
    public static final Limits DEFAULT = new Limits(40, 70);

    public Limits {
        if (review < 1 || decline <= review || decline > HIGHEST_SCORE) {
            throw new IllegalArgumentException("0 < review < decline <= " + HIGHEST_SCORE);
        }
    }

    public Outcome outcome(int score) {
        if (score >= decline) {
            return Outcome.DECLINE;
        }
        return score >= review ? Outcome.REVIEW : Outcome.APPROVE;
    }
}
