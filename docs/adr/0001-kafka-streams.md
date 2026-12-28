# ADR-0001: Kafka Streams with transactions

Status: accepted

## Context

A decision needs the history of the customer, and it has to be there within a fraction of a second. After a crash no payment may be without a decision, and none may count twice in the history.

## Decision

- **Kafka Streams, as a library in our own program.** The history of a customer lies in RocksDB next to the code that needs it. A question to it does not cross the network.
- **Partitions by customer.** One thread owns a customer, so nobody else changes the history at the same time, and there is nothing to lock.
- **Exactly once (`exactly_once_v2`).** The position in the input, the state and the decision are committed together. Consumers of the decisions read only what is committed.
- **Twelve partitions from the beginning.** The number cannot change later without moving every history.

## Alternatives

- **A plain consumer with the history in PostgreSQL or Redis.** Every payment would need several round trips, and writing to two systems without a common transaction loses or repeats something on every crash.
- **Flink.** Stronger at state of many gigabytes and at joins across keys, but a cluster to run. The state here is small and has one key.
- **At least once, and removing repetitions later.** The history itself would be wrong after a crash, and that cannot be removed later.

## Consequences

- A decision becomes visible with the commit, so the interval of commits (50 ms) is part of the time that a payment waits.
- A customer with a very high number of payments keeps one thread busy. More threads do not help with that.
