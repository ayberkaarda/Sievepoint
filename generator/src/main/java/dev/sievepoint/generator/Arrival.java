package dev.sievepoint.generator;

import java.time.Instant;

/**
 * A record on its way to the engine.
 *
 * @param at when it arrives, which is later than the payment
 * @param broken whether something destroyed the bytes on the way
 */
public record Arrival(Instant at, Labelled labelled, boolean broken) {}
