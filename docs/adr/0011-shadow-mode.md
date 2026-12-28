# ADR-0011: Candidates are asked by the engine that decides

Status: accepted

## Context

Before a new limit goes live somebody wants to know which payments it would have stopped, on real payments and without a risk.

## Decision

- **A revision has two lists:** the versions that are live and up to five that are in shadow. A rule can have one of each, so a change in shadow is published, ordered and explained like any other.
- **The same engine asks both,** with the same history and in the same step. The answers differ because the rules differ and for no other reason.
- **The decision carries what would have been:** the answer of the candidate, and the score and outcome with it in place of the live version of the same rule. Two candidates are not combined.
- **The server stores every payment that one of the two matched.** Payments that neither matched are only counted.
- **Whether a payment was fraud comes from the topic `labels`.** In this project the generator writes it. In a bank these would be chargebacks. The marks of analysts are not used for it, because they only see what the live rules found.

## Alternatives

- **A second engine with its own consumer group.** It cannot slow down the first one, but it has its own state and its own moment of changing rules, so some differences would come from there.
- **Only a replay.** It answers the same question about the past, and is there as well. Shadow mode needs nobody to start it and sees what is happening now.

## Consequences

- Each candidate costs time on the way of every payment. Five are the limit.
- A comparison covers the revisions in which this pair ran. If the live version changes, a new comparison begins.
