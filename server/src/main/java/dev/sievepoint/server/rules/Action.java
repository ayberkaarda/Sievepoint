package dev.sievepoint.server.rules;

/** What made a new revision. */
enum Action {
    /** The set of an empty installation. */
    BEGIN,
    ACTIVATE,
    ROLL_BACK,
    RETIRE,
    /** Other scores for review and decline. */
    LIMITS,
    /** A version is asked about every payment and decides nothing. */
    SHADOW,
    END_SHADOW
}
