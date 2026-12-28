package dev.sievepoint.server.rules;

/** What made a new revision. */
enum Action {
    /** The set of an empty installation. */
    BEGIN,
    ACTIVATE,
    ROLL_BACK,
    RETIRE,
    /** Other scores for review and decline. */
    LIMITS
}
