package dev.sievepoint.generator;

import dev.sievepoint.domain.Payment;
import java.util.Optional;

/** A payment and the truth about it, which the engine never gets to see. */
public record Labelled(Payment payment, Optional<Pattern> fraud) {}
