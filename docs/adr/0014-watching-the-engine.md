# ADR-0014: Two times are measured, and few payments are traced

Status: accepted

## Context

An operator wants to know how long somebody at a till waits, what the rules are doing, and where the time of a single payment went. The engine works on thousands of payments in one transaction, so its own clock does not see the end of the wait.

## Decision

- **The wait is measured twice.** The engine measures from the arrival in Kafka to the decision. The server, which only reads committed records, measures from the arrival until it has read the decision to copy it to the database. The difference is the commit, and the time by which the server is behind.
- **Counters of the engine are for watching.** If a transaction is given up, its payments are counted again. The exact numbers are in the topics, and `audit` compares them.
- **One payment in a hundred is traced,** from the engine through the second way by device to the row in PostgreSQL. The context is in the headers of the records. A sender that begins a trace itself decides for its own payment.
- **Headers never reach a rule,** so a trace cannot change a decision.
- **Metrics and traces are sent with OTLP** and are off by default. `/actuator/prometheus` is there as well, on the port that is not published.

## Alternatives

- **A trace for each payment.** At 5,000 per second it costs more than the decision.
- **The agent of OpenTelemetry.** It makes a span for each poll of Kafka and does not know what a decision is.

## Consequences

- If the server is slow or was away, its number grows, although anybody else who reads committed records had the decision in time. The number alone does not say how long a till waited. If a batch is read again after an error, it is measured again.
- The clocks of the broker and the programs have to agree, or the times are wrong by the difference.
