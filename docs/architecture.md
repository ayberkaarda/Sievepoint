# Architecture

Sievepoint decides about payments while they happen: `APPROVE`, `REVIEW` or `DECLINE`. This document says how it is built. The reasons for each decision are in [adr](adr).

Parts that a later phase adds are marked with its number. The [phases](#phases) are at the end.

## What it promises

1. **Every valid payment gets one decision,** also if it is sent twice. Reading a payment, changing the state and writing the decision are one Kafka transaction, so a crash in between leaves nothing half done.
2. **A decision can be explained.** It carries its score, every rule that was asked, the version of each rule, and the values that the rule looked at.
3. **The same payments with the same rules give the same decisions.** Nothing in a decision depends on the time of day, on the number of instances or on what happened to other customers ([ADR-0007](adr/0007-late-payments.md)).
4. **A broken record stops nobody.** It is put aside, byte for byte as it came, with the reason.

## Parts

```mermaid
flowchart LR
    generator[generator: invented customers] -- transactions --> kafka[(Kafka)]
    kafka -- transactions --> engine
    subgraph sievepoint [Sievepoint]
        engine[engine: Kafka Streams, state of each customer]
        server["server: API, rules, decisions"]
        domain[domain: rules without a framework]
        engine --> domain
        server --> domain
    end
    engine -- decisions, dead letters --> kafka
    kafka -- decisions --> server
    server -- rulesets --> kafka
    kafka -- rulesets --> engine
    server --> postgres[(PostgreSQL)]
    engine -- schemas --> registry[(Schema registry)]
```

| Module | What it is |
| --- | --- |
| `domain` | Rules, payments and decisions. Compiles against the JDK alone |
| `schemas` | What is in the topics, as Avro schemas, and the way between them and the domain |
| `engine` | Decides. A process of its own, because it grows with the partitions of the topic and must not stop when somebody uses the API ([ADR-0002](adr/0002-the-engine-is-a-process-of-its-own.md)) |
| `server` | The API: rules and decisions, and cases and replays *(4)*. The only one that uses PostgreSQL |
| `generator` | Plays customers and fraudsters from a seed, and checks from the outside that no decision is missing. Never needed in production |

## Topics

| Topic | Key | What is in it | Partitions |
| --- | --- | --- | ---: |
| `transactions` | customer | Payments to decide about | 12 |
| `decisions` | customer | The payment, the outcome and the reasons | 12 |
| `transactions-dead-letters` | as it came | Records that are not a payment, with the reason and the origin in the headers | 1 |
| `rulesets` | `live` | The rules that are live, always as a whole | 1 |

The broker writes its own time on every record. A payment has two times: `occurredAt` is when the customer paid and all rules use it, `receivedAt` is when Kafka got it.

Schemas are registered once before the programs start, and the registry only takes a change that programs of all versions can read ([ADR-0004](adr/0004-avro-with-a-registry.md)).

## The way of a payment

```mermaid
flowchart TB
    source([transactions]) --> readable{can be read?}
    readable -- no --> dead([dead letters: MALFORMED])
    readable -- yes --> possible{can be true?}
    possible -- no --> invalid([dead letters: INVALID])
    possible -- yes --> key{key is the customer?}
    key -- no --> wrong([dead letters: WRONG_KEY])
    key -- yes --> known{decided before?}
    known -- yes, the same --> nothing([nothing: the decision is there])
    known -- yes, with other values --> conflict([dead letters: CONFLICT])
    known -- no --> rules[ask every live rule, with the history]
    rules --> score[add up the points, 100 at most]
    score --> remember[remember the payment]
    remember --> out([decisions])
```

A score of 40 holds a payment for a person, and one of 70 declines it.

## Rules are data

A rule is a kind and some numbers, for example "amount" and "over 1,000 euros". There is no language for conditions, so whoever may change rules cannot make the engine run anything ([ADR-0003](adr/0003-rules-are-data.md)). A version never changes. Whoever wants another limit makes another version.

| Kind | Matches when |
| --- | --- |
| Amount | The amount is above a limit |
| Velocity | The number or the sum of the payments in a window reaches a limit |
| Impossible travel | The way from the last payment would have been faster than a limit |
| New device | The customer has paid before, but not with this device |
| Spending | The amount is a multiple of the usual one, which is the mean of the 30 days before |

### Versions and revisions

```mermaid
stateDiagram-v2
    [*] --> DRAFT: add a version
    DRAFT --> LIVE: activate
    LIVE --> RETIRED: activate another version, or take the rule out
    LIVE --> ROLLED_BACK: roll back
    RETIRED --> LIVE: activate, or roll back to it
    ROLLED_BACK --> LIVE: activate
```

At most one version of a rule is live. All live versions together with the two limits are a **revision**. Every change makes a new one, says who made it, and replaces the old one as a whole ([ADR-0008](adr/0008-versions-and-revisions.md)). Whoever changes something names the revision that they have seen, and gets `rules_changed` if somebody was faster.

The server stores a revision first and sends it to the topic `rulesets` afterwards. Each engine has the whole topic in memory and looks at it before each payment, so a payment is decided with one revision and never with a half of two ([ADR-0009](adr/0009-how-rules-reach-the-engines.md)). A decision names its revision.

## The history of a customer

Two stores on the disk of the instance that owns the customer, each with a copy in Kafka ([ADR-0006](adr/0006-the-history-of-a-customer.md)):

| Store | What is in it | How long |
| --- | --- | --- |
| `history` | Every payment: time, amount and place | 24 hours and 5 minutes, which is the longest window and the grace period. The last payment before the grace period always stays |
| `profiles` | The newest time, the last 50 devices, and the number and sum of payments on each day | 31 days, devices without a limit of time |

Both belong to the engine alone. A replay keeps the same things on the heap, and a test compares the two.

## Late payments

A payment is late if the same customer has a younger one already.

| How late | What happens |
| --- | --- |
| Up to 5 minutes | It is decided as if it had come in time: rules look at what was before it. Decisions that were made already stay as they are |
| More | It is `TOO_LATE`. Rules that need the history are not asked, the history stays as it is, and the outcome is at least `REVIEW`, so a person looks at it |

A payment that comes again within the history is recognised by its ID and its time.

## The database

The server copies every decision to PostgreSQL, because nobody can look for one customer in Kafka ([ADR-0010](adr/0010-decisions-in-postgresql.md)). It works with a role that can add versions, revisions and decisions, and can neither change nor delete them. The schema belongs to another role, which only the migration uses.

## Who may do what

Every call of the API has a key: `Authorization: Bearer ...`. The database only has the hash of it. The name of the key is written next to every change.

| Role | May |
| --- | --- |
| `READER` | Read rules and decisions |
| `ANALYST` | Also decide about cases *(4)* |
| `ADMIN` | Also change rules and keys |

The document of the API is in [openapi.json](openapi.json), and a running server shows it at `/docs`.

## When something fails

| What | What happens |
| --- | --- |
| A record cannot be read | It goes to the dead letters, the next one is decided |
| A schema is unknown | The same. Whoever sent it did not use a registered one |
| The registry is away | Schemas that are known go on working. For an unknown one the engine waits and tries again: that is not the fault of the payment, so it is not put aside |
| The engine dies | The open transaction is discarded. After 10 seconds the others notice, read the history from Kafka and go on after the last commit |
| The engine is stopped | It tells the others, and they go on at once |
| Kafka is away | Payments wait at the sender. Nothing is decided and nothing is lost. Rules can still be changed, and the engines get the change later |
| The server or PostgreSQL is away | The engine goes on with the rules that it has. Decisions wait in Kafka until they can be copied |
| There are no rules yet | The engine waits. Payments are decided when the server has published the first revision |
| An engine does not know a kind of rule | It is older than the server. It goes on with the revision before and says so in its log |

## Phases

1. Schemas, the generator, rules without state, dead letters.
2. The history of each customer: velocity, travel, devices and spending, with late and repeated payments.
3. Rules that change while the engine runs, with versions and roll back, and the store of decisions.
4. Shadow mode, replay, and cases for analysts.
5. Observability, failure tests and the benchmark report.
6. The console, an Angular application.
