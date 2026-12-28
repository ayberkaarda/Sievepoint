# ADR-0009: Rules reach the engines through a topic

Status: accepted

## Context

Several engines have to use new rules within seconds, without a restart, and must go on when the server or the database is away. A change must not be lost, and nobody may be told about a change that the database refused.

## Decision

- **The table of revisions is the outbox.** A change is one transaction in PostgreSQL. A job then sends every revision that has no time of publishing, oldest first, and writes the time when Kafka has confirmed it. A crash in between sends a revision twice, which changes nothing.
- **One record has the whole set.** The key is the revision, and the topic keeps every key. An engine that starts reads all of them, which are a few hundred bytes for each change.
- **Engines keep the topic as a global table.** Kafka Streams reads it to its end before the first payment, on every instance.
- **The highest revision that an engine can read is the one that counts,** in whatever order they arrive. An engine that has run for a month and one that starts now come to the same answer. The server says the newest one again every minute, and the engine then tries every higher revision that it has, for the case that the registry was away when they came.
- **An engine waits for its first rules.** Without rules it could only approve everything.
- **A set that an engine cannot read is not used,** and it goes on with the one before. That is also true after a restart, because the one before is still in the topic. This happens if the server knows a kind of rule that an older engine does not.

## Alternatives

- **One key for the live set.** Compaction then leaves only the last record. If an engine cannot read that one, it has no rules at all after a restart, and an old record that comes late replaces a newer one.
- **Engines ask the server.** They would need it to start, and would find a change only when they ask again.
- **Engines read the database.** The same, and the load grows with the engines.
- **Change data capture on the table.** It reads the log of the database, needs a further service, and would send rows instead of a set.

## Consequences

- For a moment some engines have the new rules and others do not. The revision in each decision says which.
- A replay cannot ask the clock which rules to use. It takes the revision from the decision.
- If the database is restored from a backup, its next revision has a number that the engines have seen already, and they ignore it. The topic `rulesets` has to be emptied then, and the engines restarted.
