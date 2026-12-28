# ADR-0012: What needs other customers is found after the decision

Status: accepted

## Context

State is divided by customer, because almost every rule asks about one customer. A device that is used for many customers can only be found where all payments of the device come together. Analysts need one list, whatever the reason is.

## Decision

- **An explicit second key.** The engine writes each decided payment to `device-sightings` under the key of the device, in the same transaction as the decision, and reads it again in a second step with its own state.
- **The decision does not wait for it.** The way through Kafka again costs a commit, which is too long for a payment. The rule therefore adds nothing to a score, and the decision says `ASKED_LATER`.
- **The rules of the decision are asked,** even if others are live by then, because the decision has promised it. They travel with the payment, so the second step does not have to know the revision.
- **Its result is an alert,** which opens a case for each payment from the fourth customer on.
- **The rule is versioned like the others,** but cannot be in shadow: there is no score to compare.
- **A case is a row next to the decision.** It has a mark, a version against overwriting, and a list of events that nobody can change. The decision itself is never touched.
- **Approved payments with a score of 25 or more are cases as well.** Otherwise nobody would ever see what the rules nearly found.

## Alternatives

- **Everything under one key.** Then one instance has to see all payments.
- **Asking a shared database for each payment.** Another system in the way of a decision, and answers that depend on the moment.
- **Dividing by device first and by customer afterwards.** Every payment would wait for two ways through Kafka.

## Consequences

- The first three payments of a device farm are not found. The case names the other customers, so an analyst can look at them.
- If two customers have a payment with the same ID, the case is about the one whose decision is in the table. An alert about the other one stays in its topic.
- In which order payments of different customers arrive at the device is not fixed. An alert can name one customer more or less in a second run, so alerts are not part of a replay.
