# ADR-0008: Every change makes a new revision of the whole set

Status: accepted

## Context

Rules change every week, and a wrong limit stops honest customers within minutes. So people have to be able to go back at once, and to say later which rules a payment was decided with.

## Decision

- **A version of a rule never changes.** Another limit is another version. A version that was added is a draft until somebody activates it.
- **A revision is the whole set:** every live version and the two limits. It has a number, and says who changed what. Each revision lists all its versions, so it can be read without the ones before it.
- **What a version is now is worked out from the revisions** and is stored nowhere. There is no status that could contradict the history.
- **Roll back goes to the version that was live before** and was not itself rolled back. Going back twice goes back two versions. Once a rule was taken out, nobody goes back to before that by accident.
- **Every change names the revision that the person has seen.** If there is a newer one the change is refused. Changes run one after the other under a lock of the database.
- **The database refuses updates.** The role of the server has no right to change or delete a version or a revision.

## Alternatives

- **A column "live" on the version.** Simple to read. The past would need a second table, and both could disagree.
- **Only storing differences.** Smaller. With at most 50 live rules the whole list is small enough, and a replay reads any revision with one query.

## Consequences

- Two people who change different rules at the same moment get in the way of each other. One of them has to look again, which is wanted: both change how payments are scored.
- A version that was a mistake stays visible as a draft.
