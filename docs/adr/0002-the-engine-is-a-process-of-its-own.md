# ADR-0002: The engine is a process of its own

Status: accepted

## Context

The project begins as one program with clear modules, and a part becomes a process only if a requirement needs it.

## Decision

**The engine runs alone, apart from the API.**

- It grows by adding instances up to the number of partitions. The API does not need twelve instances.
- Starting it moves partitions between instances. A new version of the API must not cause that.
- It holds state on a disk and needs memory for it, the API has neither.
- Decisions go on when PostgreSQL or the API is away.

Everything else, which is rules, cases, replays and the store of decisions, is one program.

## Alternatives

- **One program for everything** saves a container. Every release of the console would interrupt decisions.

## Consequences

- The two only speak through topics, so the schemas are a contract that has to be kept ([ADR-0004](0004-avro-with-a-registry.md)).
