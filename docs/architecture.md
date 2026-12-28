# Architecture

Sievepoint decides about payments while they happen: `APPROVE`, `REVIEW` or `DECLINE`. This document says how it is built. The reasons for each decision are in [adr](adr).

The [phases](#phases) in which it was built are at the end.

## What it promises

1. **Every valid payment gets one decision,** also if it is sent twice. Reading a payment, changing the state and writing the decision are one Kafka transaction, so a crash in between leaves nothing half done.
2. **A decision can be explained.** It carries its score, every rule that was asked, the version of each rule, and the values that the rule looked at.
3. **The same payments with the same rules give the same decisions.** Nothing in a decision depends on the time of day, on the number of instances or on what happened to other customers ([ADR-0007](adr/0007-late-payments.md)).
4. **A broken record stops nobody.** It is put aside, byte for byte as it came, with the reason.

## Parts

```mermaid
flowchart LR
    web[web: the console] -- API --> server
    generator[generator: invented customers] -- transactions --> kafka[(Kafka)]
    kafka -- transactions --> engine
    subgraph sievepoint [Sievepoint]
        engine[engine: Kafka Streams, state of each customer]
        server["server: API, rules, decisions, cases"]
        replay[replay: the same program, decides again]
        domain[domain: rules without a framework]
        engine --> domain
        server --> domain
        replay --> domain
    end
    engine -- decisions, alerts, dead letters --> kafka
    kafka -- decisions, alerts, labels --> server
    kafka -- transactions, decisions --> replay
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
| `server` | The API: rules, decisions, cases and replays. The only one that uses PostgreSQL. A second process of the same program works on replays |
| `web` | The console for analysts and whoever is responsible for the rules. An Angular application that uses nothing but the API. The API key stays in the tab ([ADR-0015](adr/0015-an-api-key-in-the-browser.md)) |
| `generator` | Plays customers and fraudsters from a seed, and checks from the outside that no decision is missing. Never needed in production |

## Topics

| Topic | Key | What is in it | Partitions |
| --- | --- | --- | ---: |
| `transactions` | customer | Payments to decide about | 12 |
| `decisions` | customer | The payment, the outcome and the reasons | 12 |
| `transactions-dead-letters` | as it came | Records that are not a payment, with the reason and the origin in the headers | 1 |
| `rulesets` | revision | Every set of rules that was ever live or in shadow, always as a whole. Never deleted | 1 |
| `device-sightings` | device | Decided payments once more, for rules that need all customers of a device | 12 |
| `alerts` | customer | What was found after the decision | 1 |
| `labels` | payment | Which payments were fraud. The generator writes it, and the engine never reads it | 1 |

The broker writes its own time on every record. A payment has two times: `occurredAt` is when the customer paid and all rules use it, `receivedAt` is when Kafka got it.

Schemas are registered once before the programs start, and the registry only takes a change that programs of all versions can read ([ADR-0004](adr/0004-avro-with-a-registry.md)).

## The way of a payment

```mermaid
flowchart TB
    source([transactions]) --> readable{can be read?}
    readable -- no --> dead([dead letters: MALFORMED])
    readable -- yes --> possible{can be true?}
    possible -- no --> invalid([dead letters: INVALID])
    possible -- yes --> key{key is the customer, on the right partition?}
    key -- no --> wrong([dead letters: WRONG_KEY, WRONG_PARTITION])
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
| New device | The customer has paid before, but not with this device until a short time ago |
| Spending | The amount is a multiple of the usual one, which is the mean of the 30 days before |
| Shared device | The device paid for many customers in a window. Asked after the decision, see [below](#devices-of-many-customers) |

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

### In shadow

A version can be asked about every payment without deciding anything. The decision then also says what the version answered, and what the score and the outcome would have been with it in place of the live one ([ADR-0011](adr/0011-shadow-mode.md)). The server compares both: how many payments only one of them matched, which outcomes would have changed, and how many of these payments were fraud.

## Devices of many customers

One device that pays with the cards of many customers looks almost honest to each of them. The payments of a device are spread over all partitions, so the engine sends every decided payment through `device-sightings` once more, with the device as the key. What it finds there comes after the decision and cannot change it. It becomes an alert, and the alert a case ([ADR-0012](adr/0012-cases-and-shared-devices.md)).

## The history of a customer

Two stores on the disk of the instance that owns the customer (a third one, `devices`, has the payments of each device for a day), each with a copy in Kafka ([ADR-0006](adr/0006-the-history-of-a-customer.md)):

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

## Cases

A payment becomes a case if it was not approved, if its score is 25 or more, or if there is an alert about it. An analyst marks it as fraud or as legitimate and can take the mark back. Every step is kept with the name of who did it. A mark changes nothing about the payment and is not used by any rule.

## Replay

```mermaid
flowchart LR
    transactions[(transactions)] --> replay
    decisions[(decisions)] --> replay
    replay[decide again, history on the heap] --> report[(report: identical, digest, comparison)]
```

A replay reads both topics side by side from their beginning and decides about each payment again, with the revision that its decision names. It uses the same class as the engine ([ADR-0013](adr/0013-replay.md)). The report says how many decisions came out the same, with every score, rule and value, and has a digest over all of them. With a version of a rule it also says what would have happened if that version had been live.

## Who may do what

Every call of the API has a key: `Authorization: Bearer ...`. The database only has the hash of it. The name of the key is written next to every change.

| Role | May |
| --- | --- |
| `READER` | Read rules and decisions |
| `ANALYST` | Also read and mark cases, and start and read replays |
| `ADMIN` | Also change rules and keys |

The document of the API is in [openapi.json](openapi.json), and a running server shows it at `/docs`.

## Watching it

```sh
SIEVEPOINT_TELEMETRY=true docker compose --profile observability up -d --wait
```

Grafana is at `http://localhost:3001` (admin, admin) with a dashboard: how long payments wait, how many are waiting, which rules match, dead letters, and open cases. One payment in a hundred has a trace through the engine and the server ([ADR-0014](adr/0014-watching-the-engine.md)). All programs write their log as JSON.

## When something fails

| What | What happens |
| --- | --- |
| A record cannot be read | It goes to the dead letters, the next one is decided |
| A sender divides customers in another way than the Kafka client for Java | Its payments go to the dead letters as `WRONG_PARTITION`. The history of one customer in two places would give wrong answers without a word. Clients based on librdkafka need `partitioner=murmur2_random` |
| Two payments have the same ID | If customer and time are the same too, it is a repetition or a conflict, see [ADR-0007](adr/0007-late-payments.md). Otherwise the engine decides about both. PostgreSQL has the first one in `decision` and the other in `reused_id`, and the log says so. It is a mistake of the sender |
| A topic exists with other partitions or times | The setup stops and says which one |
| A schema is unknown | The same. Whoever sent it did not use a registered one |
| The registry is away | Schemas that are known go on working. For an unknown one the engine waits and tries again: that is not the fault of the payment, so it is not put aside |
| The engine dies | The open transaction is discarded. After 10 seconds the others notice, read the history from Kafka and go on after the last commit |
| The engine is stopped | It tells the others, and they go on at once |
| Kafka is away | Payments wait at the sender. Nothing is decided and nothing is lost. Rules can still be changed, and the engines get the change later |
| The server or PostgreSQL is away | The engine goes on with the rules that it has. Decisions wait in Kafka until they can be copied |
| There are no rules yet | The engine waits. Payments are decided when the server has published the first revision |
| A process dies during a replay | Another one starts it again after a minute, three times at most |
| An engine does not know a kind of rule | It is older than the server. It goes on with the newest revision that it knows, also after a restart, and says so in its log |

## Phases

1. Schemas, the generator, rules without state, dead letters.
2. The history of each customer: velocity, travel, devices and spending, with late and repeated payments.
3. Rules that change while the engine runs, with versions and roll back, and the store of decisions.
4. Shadow mode, replay, and cases for analysts.
5. Observability, failure tests and the [benchmark report](benchmarks.md).
6. The console, an Angular application.
