# ADR-0009: Rules reach the engines through a topic

Status: accepted

## Context

Several engines have to use new rules within seconds, without a restart, and must go on when the server or the database is away. A change must not be lost, and nobody may be told about a change that the database refused.

## Decision

- **The table of revisions is the outbox.** A change is one transaction in PostgreSQL. A job then sends every revision that has no time of publishing, oldest first, and writes the time when Kafka has confirmed it. A crash in between sends a revision twice, which changes nothing.
- **One record has the whole set.** The topic is compacted and has one key, so an engine that starts reads one record.
- **Engines keep the topic as a global table.** Kafka Streams reads it to its end before the first payment, on every instance.
- **An engine never goes back to a lower revision by itself.** One server publishes at a time, under a lock. If a connection breaks at the wrong moment an old record could still come late, so engines ignore it, and the server says the newest revision again every minute.
- **An engine waits for its first rules.** Without rules it could only approve everything.
- **A set that an engine cannot read is not used,** and it goes on with the one before. This happens if the server knows a kind of rule that an older engine does not.

## Alternatives

- **Engines ask the server.** They would need it to start, and would find a change only when they ask again.
- **Engines read the database.** The same, and the load grows with the engines.
- **Change data capture on the table.** It reads the log of the database, needs a further service, and would send rows instead of a set.

## Consequences

- For a moment some engines have the new rules and others do not. The revision in each decision says which.
- A replay cannot ask the clock which rules to use. It takes the revision from the decision.
- If the database is restored from a backup, its next revision has a number that the engines have seen already, and they ignore it. The topic `rulesets` has to be emptied then, and the engines restarted.
