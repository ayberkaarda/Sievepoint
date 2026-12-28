# ADR-0007: A payment is late compared with the same customer

Status: accepted

## Context

Payments overtake each other on their way. An engine has to say how long it waits for late ones and what happens afterwards. Nobody at a till can wait for the answer until the grace period is over.

## Decision

- **Every payment is decided at once.** The grace period is not a time to wait. It is how far back the history is complete.
- **Late means later than a younger payment of the same customer,** and not later than the newest payment of the partition, which is how Kafka Streams does it.
- **Within 5 minutes** a late payment gets the answer that it would have had in time, and takes its place in the history. When the grace period is over, the history is the same as if everything had come in order.
- **After that** the rules that need the history are not asked, nothing is changed, and the payment is at least held for a person. Guessing with an incomplete history could approve what should not be approved.
- **Decisions are never changed afterwards.** If the late payment would have made a younger one suspicious, that is not found. A card payment cannot be taken back by an engine.

## Alternatives

- **The time of the partition.** A terminal that was offline for an hour would be too late because some other customer paid a minute ago, although nothing is missing in its own history. Decisions would depend on who shares a partition, and a replay with another number of partitions would differ.
- **Waiting for the grace period** gives better answers and is useless for a card payment.
- **Discarding what is too late,** as windows usually do. A payment without a decision is the one thing that must not happen.

## Consequences

- A payment is recognised for a day after it came, however old it was. The day is measured by what the customer pays. What is repeated later gets a second decision, `TOO_LATE`. Consumers use the ID of the payment as their key.
- A payment with the same customer, ID and time but another amount, place, card, device or merchant is a conflict and goes to the dead letters.
- A profile keeps the 50 devices that were used last. If a customer has more of them, the order of late payments can matter: a device can be forgotten because of a payment that is younger than the late one, and then it counts as new.
- A repeated payment has to have the same time as before. With another time it is another payment.
