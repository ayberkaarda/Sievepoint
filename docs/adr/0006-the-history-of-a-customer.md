# ADR-0006: The history is a sorted list and not a window of the library

Status: accepted

## Context

Rules ask for the number and the sum of payments in windows, for the last place, for known devices and for the usual amount. The length of a window is part of a rule, and rules change while the engine runs.

## Decision

- **Every payment of the last day is kept, sorted by customer and time.** A rule with a window reads a range. A new rule with another window has its answer at once, because the payments are there already.
- **What reaches further back is kept as a summary:** devices with their first and last time, and the number and sum of each day. Thirty days of single payments would be read on every decision.
- **The usual amount is the mean of the 30 full days before.** The day itself does not count, so a thief cannot make high amounts usual within an hour, and a late payment of the same day changes nothing.
- **Old payments are deleted when the customer pays again.** There is no clean-up by the clock, because the state would then depend on when it ran. A customer who never comes back leaves the payments of one day.
- **The state has its own format,** Avro with the fingerprint of the schema in front of each value. The registry is not asked for it. A test knows the fingerprints, so nobody changes the format without teaching the engine the one before.

## Alternatives

- **The windows of Kafka Streams.** Their length is fixed when the program starts, so a new window means a new program and an empty store. They also close by the time of the whole partition, see [ADR-0007](0007-late-payments.md).
- **Counters for each rule and customer.** Smaller and faster to read. A new rule would begin with nothing, and shadow mode could not compare it for a day.
- **One value with everything of a customer.** Simple, but the whole list is written again for each payment.

## Consequences

- A long window costs more for customers who pay very often: all payments of the window are read each time.
- A window can be 24 hours at most.
- There is no release yet, and the format changed while the engine was built. State, topics and tables of an earlier commit are not brought along: begin with empty volumes, `docker compose down -v`.
