package dev.sievepoint.domain;

/**
 * What would have happened if a candidate had been live in place of the version that was. It changes nothing about the
 * decision.
 */
public record Shadow(RuleResult result, int score, Outcome outcome) {}
