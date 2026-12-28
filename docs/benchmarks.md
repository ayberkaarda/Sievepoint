# Benchmarks

Four questions matter for an engine like this one. How long does somebody at a till wait? What happens if a part of it dies? Would it decide the same again? And how much of the fraud does it find?

Everything ran on one computer, the generator too: AMD Ryzen 5 7600 with 12 threads, 15 GB of memory for Docker 29.10, Windows 11. There is one broker with one copy of each topic. In production there are three, and waiting for the copies takes longer.

## How long a payment waits

One engine with four threads. 50,000 customers get three days of history first, 452,732 payments. Then payments are sent at a fixed rate for 20 seconds each. The server copies every decision to PostgreSQL meanwhile.

The time begins when the payment should have been sent and ends when a reader of committed records has the decision. If something is slow and a payment is sent late, that counts as waiting.

| Sent per second | Decided per second | p50 | p95 | p99 | Longest |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 990 | 35 ms | 63 ms | 88 ms | 152 ms |
| 2,500 | 2,474 | 36 ms | 61 ms | 69 ms | 123 ms |
| 5,000 | 4,949 | 36 ms | 62 ms | 73 ms | 150 ms |
| 10,000 | 9,895 | 37 ms | 66 ms | 86 ms | 153 ms |
| 15,000 | 14,842 | 42 ms | 90 ms | 126 ms | 190 ms |
| 20,000 | 18,191 | 563 ms | 1,849 ms | 2,324 ms | 2,813 ms |

**15,000 per second is what one engine kept up with here.** At 20,000 it falls behind, and the wait grows for as long as that goes on. A little less is decided than sent because about one record in two hundred is a repetition or broken, which the generator does on purpose.

**The numbers move between runs.** Of three runs, the first one did not keep up with 10,000 per second: 8,126 were decided and the p99 was 5.5 seconds. That run had no warm-up. In the two after it the p99 at that rate was 116 ms and 86 ms. Nothing else was changed, and the reason was not looked for further. Twenty seconds also say nothing about a whole day.

Most of the wait is the commit. The engine commits every 50 ms, and a decision can only be read afterwards.

**What can be checked.** [throughput.csv](../load/throughput.csv) has each second of the last run: how many payments of that second got an answer, and their p50, p99 and longest wait. The column "Longest" can be read from it. The other columns come from the summary that the tool printed at the end of each rate. A percentile of 20 seconds cannot be made out of 20 percentiles, and the file does not say when the last answer came. The numbers of the earlier runs come from such summaries too, and those runs are not in the repository. Every payment got an answer in the last run, which is also only in the summary.

## Killing parts of it

500 payments per second for 70 seconds, with two engines that keep a copy of each other's state. One engine, Kafka and PostgreSQL are killed with `SIGKILL` in turn. In this run the engine came back after about 15 seconds.

![How long a payment waits for its decision while parts of the system are killed](images/failures.svg)

| Killed | What happened | Longest wait |
| --- | --- | ---: |
| One of two engines | Half of the customers waited until the other engine took over | 10.6 s |
| Kafka, started again after 2 s | Everybody waited | 18.0 s |
| PostgreSQL, started again after 3 s | The engine does not need it. The server caught up later | no effect found |

| | |
| --- | ---: |
| Payments, with the history | 158,733 |
| Without a decision | 0 |
| With two decisions | 0 |
| Decisions in PostgreSQL | 158,733 |

**Of the 10.6 seconds, 10 are the time after which Kafka believes that an engine is dead.** Less time would call an engine dead that only pauses. An engine that is stopped and not killed says so, and the others go on at once.

PostgreSQL was killed while the engines were still catching up after Kafka, so its effect is only visible from second 58 on, where the waits are as before.

**What can be checked.** [failures.csv](../load/failures.csv) has each second, and the graph and the longest waits are made from it. It only has the 34,835 payments of these 70 seconds that needed an answer and got one. The table with 158,733 payments also has the history and the warm-up. It comes from `audit`, which compares the topics, and from a count in the database. Both were printed at the end and are not in the file.

Every pull request runs this test, with 200 payments per second. **The script is stricter now than in the run above.** It lasts 150 seconds. The engine and PostgreSQL only come back after payments that arrived without them were decided, in each of the 12 partitions. So the numbers above are from shorter breaks than the script makes today.

## Deciding again

`scripts/smoke.sh` changes the rules while payments arrive, puts a version in shadow, and then replays everything in the process for replays.

| | |
| --- | ---: |
| Payments decided again | 455,860 |
| With the same outcome, score, rules and values | 455,860 |
| Time | 7.7 s |

## What the rules find

**These payments are invented, and so is the fraud.** The numbers show that the rules do what they say. They do not predict anything about real customers.

5,000 customers for 30 days: 458,204 payments, 1,583 of them fraud. The rules and their limits were chosen while looking at the generator's seed 20261228, so this is another one, seed 7. An attack is everything that happened to one customer on one day, or with one device of a farm, also after midnight.

| Pattern | Payments | Stopped | Became a case | Attacks | Attacks with a case |
| --- | ---: | ---: | ---: | ---: | ---: |
| Impossible travel | 62 | 100.0 % | 100.0 % | 62 | 62 |
| Account takeover | 110 | 90.0 % | 90.9 % | 72 | 68 |
| Spending spree | 468 | 18.4 % | 70.1 % | 70 | 70 |
| Card testing | 497 | 54.5 % | 56.1 % | 54 | 54 |
| Device farm | 446 | 0.0 % | 24.7 % | 70 | 54 |

The columns with percentages are the recall. Stopped means `REVIEW` or `DECLINE`.

| What was found | Payments | Fraud | Precision |
| --- | ---: | ---: | ---: |
| Stopped | 799 | 518 | 64.8 % |
| Cases | 1,777 | 879 | 49.5 % |
| Rule: shared device | 110 | 110 | 100.0 % |
| Rule: velocity | 471 | 468 | 99.4 % |
| Rule: impossible travel | 75 | 62 | 82.7 % |
| Rule: spending | 1,110 | 317 | 28.6 % |
| Rule: new device | 4,677 | 1,093 | 23.4 % |
| Rule: amount | 249 | 47 | 18.9 % |

0.62 of 1,000 honest payments were stopped.

- **Card testing** begins with four small payments that look like any others. The rule sees the fifth.
- **Device farms** are never stopped, because the rule is asked after the decision ([ADR-0012](adr/0012-cases-and-shared-devices.md)). The first three customers of a device are not found at all.
- **The numbers of device farms move between runs.** The month is sent at once, and the payments of a device come from different partitions, so their order is another one each time. In three runs 115, 114 and 110 payments were found, and 62, 57 and 54 attacks. The table has the last run.
- **A spending spree** is usually only one rule, and no rule alone is enough to hold a payment. Most of these become cases.

## How to repeat it

```sh
load/throughput.sh   # about four minutes, writes load/throughput.csv
load/failures.sh     # about five minutes, writes load/failures.csv
load/detection.sh    # about two minutes
python load/graph.py 10 40 55
docker compose up -d --build --wait server replay engine generator && scripts/smoke.sh
```

The scripts in `load` start a stack of their own and remove it. The three numbers for the graph are the seconds that `failures.sh` prints. The ones here belong to the committed file. In Git Bash on Windows, put `MSYS_NO_PATHCONV=1` in front.
