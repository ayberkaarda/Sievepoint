# ADR-0010: Decisions are copied to PostgreSQL

Status: accepted

## Context

Analysts look for the payments of a customer, and the console shows why something was decided. Kafka keeps the decisions in order but cannot search them.

## Decision

- **The server reads the topic and adds the decisions in batches.** The offsets are committed after the database. If something fails, the batch comes again.
- **The ID of the payment is the key, and the first decision stays.** So a batch that comes twice changes nothing.
- **A batch that cannot be stored is tried until it works.** The engine wrote these records, so the fault is an outage or an error in our program. Skipping one would hide a payment from the people who look for fraud.
- **The results of the rules are one JSON value.** They are read together with the decision and nobody searches in them.

## Alternatives

- **Kafka Connect with a JDBC sink.** Less code, another service to run, and the cases of the next phase have to be created together with the decision.
- **Interactive queries on the state of the engine.** The engine only keeps a day, and would have to answer people while it decides.

## Consequences

- A decision can be seen a moment after it was made, and later if the database is away.
- About 1.2 KB for each decision. A large installation needs partitions by time and a limit for how long approved payments are kept.
