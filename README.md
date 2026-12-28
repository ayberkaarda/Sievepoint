# Sievepoint

Real-time fraud detection in Java: payments come in through Kafka, and each one leaves with `APPROVE`, `REVIEW` or `DECLINE` and the reasons for it.

This project is being built in [phases](docs/architecture.md#phases). How it works is in [docs/architecture.md](docs/architecture.md).

## Quick start

```sh
docker compose up -d --build   # Kafka, the schema registry, the engine and invented customers
scripts/smoke.sh               # checks that every payment has a decision
```

## Tests

```sh
./gradlew build                # formatting, static analysis, all tests; needs JDK 25 and Docker
```

## License

[MIT](LICENSE)
