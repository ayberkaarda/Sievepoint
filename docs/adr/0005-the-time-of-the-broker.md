# ADR-0005: Rules use the time of the payment, limits use the time of the broker

Status: accepted

## Context

Payments arrive late: a terminal was offline, or a sender repeats what failed. If rules used the time of arrival, ten payments of a whole day that arrive together would look like ten within a second. But the time in the payment comes from outside, and somebody can write anything there.

## Decision

- **Rules only use the time of the payment.**
- **The topic uses `LogAppendTime`:** the broker writes its own time on each record, whatever the sender says.
- **A payment that is more than a minute ahead of the time of the broker is invalid.** It would make every honest one after it look late. The minute allows for clocks that differ.

## Alternatives

- **Comparing with the clock of the engine.** A replay would come to another answer than the first run. The time of the broker is part of the record and stays the same.

## Consequences

- Retention counts from the arrival. Payments with an old time are not deleted at once.
