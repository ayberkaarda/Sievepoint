# ADR-0004: Avro with a schema registry

Status: accepted

## Context

Payments are kept for 60 days and read again in replays, by programs that are newer than the records. Senders change at other times than the engine.

## Decision

- **Avro, with the schemas in this repository** and Java classes made from them during the build.
- **The registry allows only changes that work in both directions with all versions (`FULL_TRANSITIVE`).** In practice a new field needs a default value.
- **Only the setup registers schemas.** Programs that write look theirs up and fail if it is not there. A wrong build cannot change the contract by running.
- **Reading is done by hand** and not by the deserializer of the registry, which throws the same exception for a broken record and for a registry that is away. One has to be put aside, and the other must not cost a payment.
- **Avro may only make objects of our own schema classes.** A schema can name any Java class, so version 1.12.2 asks for a list.

## Alternatives

- **Protobuf** is as good. Avro stores the schema of the writer apart from the record, which fits replays of old records, and is better known around Kafka.
- **JSON** can be read by people, repeats the names of all fields in every record and has no contract.
- **Apicurio instead of the registry of Confluent.** It has a freer licence: the Confluent Community License forbids offering the registry itself as a service, which nobody does here. The clients are under Apache 2.0.

## Consequences

- The registry has to be there when a program meets a schema for the first time. Afterwards it is not asked again.
