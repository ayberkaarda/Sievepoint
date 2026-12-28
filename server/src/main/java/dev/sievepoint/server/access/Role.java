package dev.sievepoint.server.access;

/** What a key may do. Each role includes the ones before it. */
public enum Role {
    /** Reads everything. */
    READER,
    /** Also decides about cases. */
    ANALYST,
    /** Also changes rules and keys. */
    ADMIN
}
