# ADR-0013: A replay reads both topics side by side in a process of its own

Status: accepted

## Context

A decision should be reproducible, and saying so is not enough. And people want to know what a version would have done in the last weeks, not only from now on. Both must not disturb the running engine.

## Decision

- **A replay is a plain reader.** It has no consumer group, writes to no topic, and keeps the history of customers on its own heap. There is no way from it to the state of the engine.
- **It uses the class that the engine uses.** Reading a record, refusing it and deciding are shared code. Only the place where the history is kept differs.
- **Both topics have the same partitions, and the engine writes one decision for each new payment, in order.** So the replay reads them like a zip. The next decision says which revision was live, and afterwards it has to be equal in everything but the time at which it was made. It looks at the payments that the engine has committed, so each of them has to have a decision. If one is missing, if there is one too many, or if the order does not fit, the replay stops and says so.
- **A digest over all decisions** makes the result one line: two runs with the same digest came to the same decisions.
- **A version is asked in the way of a shadow,** so one pass compares it with what was live.
- **It runs in a second process of the server.** The request puts a row into a table, and the process takes it. If it dies, another one takes over after a minute.

## Alternatives

- **The engine again with another name and other topics.** It would test Kafka Streams as well, but writes gigabytes of state and topics for each question, and the new decisions would have to be joined with the old ones.
- **Reading the payments from PostgreSQL.** They are sorted by nothing that the engine used, and repeated and late ones are gone.

## Consequences

- The profiles of all customers have to fit on the heap of the process.
- It always reads from the beginning of the topic, 60 days, even if the question is about one hour. The history before that hour decides about it.
- When old records are deleted from the topics, the first weeks have less history than the engine had. The report then says that it is not complete, and in the partitions that lost something a missing or an additional decision is not noticed.
- A decision names the rules that it was made with, and not the version of the program. If a later program calculates in another way, a replay of old decisions shows a difference. That is what it is for, but it does not say which of the two is the reason.
