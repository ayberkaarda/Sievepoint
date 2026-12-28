<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
  <img src="docs/images/logo.svg" alt="Sievepoint" width="340">
</picture>

**Fraud detection that decides while the customer waits. Every payment gets one decision, with the reasons, and the same payments get the same decisions again.**

English | [Türkçe](README.tr.md)

[![CI](https://github.com/ayberkaarda/Sievepoint/actions/workflows/ci.yml/badge.svg)](https://github.com/ayberkaarda/Sievepoint/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<img src="docs/images/cases.png" alt="The Sievepoint console: a list of payments to look at, and one of them with its score and a sentence for each rule that matched" width="900">

</div>

> **Pre-release.** All six phases are done and covered by integration, failure, load and browser tests. There is no tagged release yet. See [Project status](#project-status).

**The problem.** A card pays in Ankara, and twenty minutes later in Lisbon. The terminal in Lisbon was offline, so its payment arrives after a younger one. An engine dies in the middle of it. Somebody has just changed a limit, and next month a customer asks why the payment was declined. Sievepoint answers each payment at once, writes down what it looked at, and can decide the whole month again to show that nothing else would have come out.

**Worth a look:**

- **It is killed under load, for every pull request.** An engine, Kafka and PostgreSQL end with `SIGKILL` while payments arrive. Afterwards every payment has exactly one decision ([report](docs/benchmarks.md#killing-parts-of-it)).
- **15,000 payments per second on one desktop computer,** with a p99 of 126 ms, and the report also shows the rate at which it falls behind ([report](docs/benchmarks.md#how-long-a-payment-waits)).
- **455,860 decisions made again, all the same,** although the rules had been changed in between ([ADR-0013](docs/adr/0013-replay.md)).
- **Late means late for this customer.** One terminal that was offline does not make the payments of others late ([ADR-0007](docs/adr/0007-late-payments.md)).
- **A new rule can run in shadow first.** The engine that decides asks it too, and the console shows how many outcomes would have changed, and how many of the payments that only one of the two versions matched were labelled fraud ([ADR-0011](docs/adr/0011-shadow-mode.md)).
- **Rules are data and never code,** so nobody can make the engine run something through the API ([ADR-0003](docs/adr/0003-rules-are-data.md)).

## Features

- **Six kinds of rules:** amount, velocity, impossible travel, new device, unusual spending, and one device that pays for many customers.
- **Rules change while the engine runs.** Versions can be activated, rolled back and retired, and each decision names the revision that it was made with.
- **Explained decisions** with the score, every rule that was asked and the values that it saw.
- **Late and repeated payments** are handled on purpose, and broken records are put aside byte for byte with the reason.
- **Cases** for analysts, who mark payments as fraud or as legitimate and can take it back.
- **Replay** of the past, with the rules of that time or with another version, in a process of its own.
- **A generator** that invents customers and five patterns of fraud from a seed.
- **Console** for cases, rules and replays.
- **Metrics, traces and a dashboard.** One trace leads from the payment to the row in PostgreSQL.

Non-goals: machine learning, taking back payments that were approved, and real card data.

## Architecture

```mermaid
flowchart LR
  G["Generator<br/>invented customers"]
  WEB["Console<br/>Angular"]
  K[("Kafka<br/>payments, decisions,<br/>rules, alerts, dead letters")]
  subgraph many["Engine (Kafka Streams, any number of instances)"]
    D["Decide<br/>rules, score"]
    H[("State on disk<br/>history of each customer")]
  end
  subgraph server["Server (Spring Boot)"]
    API["API<br/>rules, decisions, cases"]
    R["Replay<br/>a process of its own"]
  end
  PG[("PostgreSQL<br/>decisions, versions, cases")]

  G -- payments --> K
  K -- "payments, rules" --> D
  D <--> H
  D -- "decisions, alerts" --> K
  K -- decisions --> API
  API -- rules --> K
  K -- "payments, decisions" --> R
  API --> PG
  R --> PG
  WEB --> API
```

**Critical path: an engine dies after it decided and before it committed**

```mermaid
sequenceDiagram
  participant T as Till
  participant K as Kafka
  participant E1 as Engine 1
  participant E2 as Engine 2
  T->>K: payment 7f3
  K->>E1: payment 7f3
  E1->>K: decision and new history, in an open transaction
  Note over E1: is killed
  Note over K: readers of committed records see nothing of it
  K->>K: after 10 seconds: engine 1 is gone, discard the transaction
  K->>E2: the customers of engine 1, their history, payment 7f3
  E2->>K: decision and history, committed
  K->>T: one decision
```

The topics, the way of a payment and what happens when something fails are in [docs/architecture.md](docs/architecture.md), the reasons are in [docs/adr/](docs/adr/).

## Guarantees

| Promise | Holds because |
|---|---|
| A valid payment gets one decision, also if it is sent twice | Reading it, changing the history and writing the decision are one Kafka transaction, and the history knows the payments of the last day ([ADR-0001](docs/adr/0001-kafka-streams.md)) |
| A decision can be explained | It carries the score, the version of every rule that was asked, and the values that they saw |
| Two engines never decide with half of a change | All live rules and limits are one revision, which replaces the old one as a whole ([ADR-0009](docs/adr/0009-how-rules-reach-the-engines.md)) |
| Up to 5 minutes late changes nothing | The rules look at what was before the payment and not at what came before it ([ADR-0007](docs/adr/0007-late-payments.md)) |
| The same payments with the same rules give the same decisions | No rule sees the clock of the computer or another customer. A replay compares every value |
| A replay cannot disturb the engine | It only reads, and keeps its history on its own heap ([ADR-0013](docs/adr/0013-replay.md)) |

A payment that is sent again more than a day later is decided a second time, so consumers use the ID of the payment as their key.

## Screenshots

Taken from the running stack with invented customers in a headless browser.

### Cases

![A payment that was marked as fraud, with a way to take it back](docs/images/case-marked.png)

![No open cases](docs/images/cases-empty.png)

### Rules

A version in shadow next to the live one: what would have changed, and which of the two was right.

![The versions of a rule and the comparison of the version in shadow with the live one](docs/images/rules.png)

Nothing goes live with one click.

![Confirm dialog that shows the live version next to the one that replaces it](docs/images/activate-confirm.png)

![Confirm dialog before a version is rolled back](docs/images/roll-back-confirm.png)

### Replay

![The report of a replay: how many decisions came out the same](docs/images/replay.png)

### Phone

<p>
  <img src="docs/images/phone-cases.png" alt="A case on a phone" width="270">
  <img src="docs/images/phone-rules.png" alt="The rules on a phone" width="270">
</p>

## Modules

| Module | Contents |
|---|---|
| `domain` | Rules, payments, history and decisions. It depends on the JDK only |
| `schemas` | The Avro schemas of the topics, and the way between them and the domain |
| `engine` | Decides. A process of its own, because it grows with the partitions of the topic |
| `server` | API, rules, decisions, cases and replays. The only one that uses PostgreSQL |
| `generator` | Plays customers and fraudsters, measures, and checks from the outside that no decision is missing. Never needed in production |
| `web` | The console. Its API types are generated from [docs/openapi.json](docs/openapi.json), which a test keeps current |

## Tech stack

| Area | Choice |
|---|---|
| Language | Java 25, TypeScript |
| Streams | Kafka 4, Kafka Streams with exactly-once processing, Avro, Confluent Schema Registry |
| Service | Spring Boot 4.2, Spring Security, explicit SQL with `JdbcClient` |
| Data | PostgreSQL 18, Flyway |
| Console | Angular, plain CSS |
| Observability | Micrometer, OpenTelemetry, Grafana |
| Tests | JUnit, jqwik, Testcontainers, ArchUnit, Vitest, Playwright |

## Quick start

**Requirements:** Docker with Docker Compose.

```sh
git clone https://github.com/ayberkaarda/Sievepoint.git
cd Sievepoint
docker compose up -d --build
```

Open http://localhost:3000 and sign in with `demo-admin-key-change-me-0123456789`. The generator first sends a month of payments of 5,000 invented customers, about 455,000, and then goes on in real time. The first cases are there after a few seconds.

The API is on http://localhost:8080, its documentation on http://localhost:8080/docs. To hold more payments, change the limits. The number of the revision is the one that `GET /v1/ruleset` shows:

```sh
curl -s localhost:8080/v1/ruleset -H 'Authorization: Bearer demo-admin-key-change-me-0123456789'
curl -s -X PUT localhost:8080/v1/ruleset/limits \
  -H 'Authorization: Bearer demo-admin-key-change-me-0123456789' \
  -H 'Content-Type: application/json' \
  -d '{"revision": 5, "review": 30, "decline": 70}'
```

The engines use the new limits as soon as the change has reached them, usually within about a second and without a restart. If somebody changed the rules in the meantime, the answer is `409` and nothing happens.

`docker compose down -v` stops everything and deletes the data.

## Observability

```sh
SIEVEPOINT_TELEMETRY=true docker compose --profile observability up -d --build
```

Grafana on http://localhost:3001 has a dashboard named Sievepoint: how long payments wait, how many are waiting, which rules match and what was put aside. What the measurements mean is in [docs/architecture.md](docs/architecture.md#watching-it).

![The dashboard with the wait of payments, decisions per second and matches of each rule](docs/images/grafana.png)

## Benchmarks

One engine with four threads and 50,000 customers. The time runs from the moment at which a payment was due until its committed decision could be read:

| Payments per second | p50 | p95 | p99 |
|---:|---:|---:|---:|
| 1,000 | 35 ms | 63 ms | 88 ms |
| 5,000 | 36 ms | 62 ms | 73 ms |
| 15,000 | 42 ms | 90 ms | 126 ms |
| 20,000, too much | 563 ms | 1,849 ms | 2,324 ms |

<img src="docs/images/failures.svg" alt="p50 and p99 for each second while an engine, Kafka and PostgreSQL are killed, on a logarithmic scale" width="760">

In the failure test two engines share the customers. When one is killed, payments wait up to 10.6 seconds until the other has taken over. Of 158,733 payments none was lost and none decided twice.

On a seed that was not used for choosing the rules, 65 % of the stopped payments were fraud, and 0.6 of 1,000 honest ones were stopped. Both the payments and the fraud are invented, so this says nothing about real customers.

Everything ran on one desktop computer. Method, all runs and their limits: [docs/benchmarks.md](docs/benchmarks.md).

## Running tests

```sh
./gradlew build                        # formatting, static analysis, all tests; needs JDK 25 and Docker
cd web && pnpm install
pnpm typecheck && pnpm lint && pnpm test && pnpm build
```

`scripts/smoke.sh` checks a running stack from the outside, including a replay. `load/failures.sh` kills it while payments arrive, `load/throughput.sh` measures the wait, and `load/detection.sh` counts what the rules find.

## CI

Every pull request has to pass these jobs:

| Job | Checks |
|---|---|
| `build` | Error Prone with warnings as errors, formatting, unit, property and integration tests against real Kafka and PostgreSQL |
| `web` | Types against the API document, lint, unit tests, production build |
| `stack` | The Compose stack from the outside: every payment has one decision, a replay comes out the same, browser tests with accessibility checks |
| `failures` | An engine, Kafka and PostgreSQL are killed under load, then payments and decisions are counted |
| `dependencies` | Known vulnerabilities in the locked dependencies of both builds |

## Security notes

- The passwords and the admin key in `docker-compose.yml` are examples. Do not use them anywhere else.
- Kafka and the registry have no passwords in Compose and are not published. Whoever can write to the topics can make payments up, so a real installation needs access rules there.
- The console keeps an API key in the session storage of the tab ([ADR-0015](docs/adr/0015-an-api-key-in-the-browser.md)). Use a key that can do no more than its reader has to.
- The server works with a database role that can add decisions and versions and can neither change nor delete them. Migrations run in a process of their own with another role.
- Compose publishes its ports only on the loopback address.

## Project status

| Phase | Scope | Status |
|---|---|---|
| 1 | Generator, schemas, rules without state, dead letters | Done |
| 2 | History of customers, windows, late and repeated payments | Done |
| 3 | Versions of rules, roll back, store of decisions | Done |
| 4 | Shadow mode, replay, cases | Done |
| 5 | Observability, failure tests, benchmarks | Done |
| 6 | Console | Done |

### Known limitations

- When an engine is killed, its customers wait about 10 seconds. Kafka needs that long to be sure.
- Card testing is noticed at the fifth payment, and a shared device with its fourth customer, when its first payments have been approved.
- A replay always reads the topics from the beginning and keeps the profiles of all customers in memory.
- Decisions and cases are kept forever. Nothing deletes old ones yet.
- All amounts are in one currency.
- The benchmarks ran with one broker. Three with copies are slower.
- The console can add a version to a rule, but not a completely new rule or a key. The API can.
- The console was tested in Chromium only, and with simulated touch instead of a real phone.

## Project structure

```
domain/       rules without a framework
schemas/      what is in the topics
engine/       Kafka Streams, state of the customers
server/       API, cases, replay, migrations
generator/    invented customers, measurements, audit
web/          the console
deploy/       Grafana dashboard
load/         load and failure tests
scripts/      sample data and smoke test
docs/         architecture, measurements, decisions
```

## Documentation

| Document | Contents |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Parts, topics, rules, late payments, what can go wrong, measurements |
| [docs/benchmarks.md](docs/benchmarks.md) | Throughput, failures, replay and detection: method, numbers and limits |
| [docs/adr/](docs/adr/) | Decision records |

## Contributing

Issues and pull requests are welcome. Run the tests above first. A change of the API also needs a new `docs/openapi.json` and `pnpm api` in `web`; the build says when one is missing. Migrations that are on `main` are never edited.

## License

Released under the [MIT License](LICENSE).
