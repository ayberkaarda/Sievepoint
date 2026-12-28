package dev.sievepoint.domain;

final class Checks {

    private Checks() {}

    static void text(String name, String value, int longest) {
        if (value == null || value.isBlank() || value.length() > longest) {
            throw new InvalidPayment("%s must have 1 to %d characters".formatted(name, longest));
        }
        if (value.chars().anyMatch(Character::isISOControl)) {
            throw new InvalidPayment("%s must not have control characters".formatted(name));
        }
    }
}
