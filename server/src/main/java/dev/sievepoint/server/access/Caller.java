package dev.sievepoint.server.access;

/** Who sent the request. The name of the key is written next to everything that it changes. */
public record Caller(String keyId, String name, Role role) {}
