# ADR-0003: Rules are data and not code

Status: accepted

## Context

People change rules without a release. The more a rule can say, the more it can break: an endless loop in the engine stops all payments, and a script is a way into the program.

## Decision

- **A rule is one of a few kinds with numbers in it.** The kinds are a sealed type in Java, so the compiler shows every place that a new kind needs.
- **Every number has a lowest and a highest value.** A window of ten years cannot be asked for.
- **Points add up.** A rule never decides alone. The score does, with one limit for `REVIEW` and one for `DECLINE`.

## Alternatives

- **An expression language** (SpEL, CEL, a DSL of our own) can say more. It needs limits for time and memory, a way to test expressions, and people who can write them. SpEL in particular can call any Java method.
- **A rule engine** such as Drools has the same questions and brings a second model of facts.

## Consequences

- A new kind of rule is a release. That has been enough so far: limits change often, kinds do not.
- Rules cannot depend on each other. "A but not B" is not possible.
