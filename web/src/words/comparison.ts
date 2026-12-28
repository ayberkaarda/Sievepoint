import type { ComparisonView, ReplayReport } from '../api/types';
import { count, many } from './number';

export interface Counted {
  payments: number;
  fraud: number;
}

/** Payments whose outcome would have been another one. */
export interface Change {
  from: string;
  to: string;
  payments: number;
  /**
   * Those that only one of the two matched. The others differ because of the points. A replay does not count it, because
   * its report has the outcomes and the matches apart.
   */
  disagreed?: number;
  why: string;
}

/** Two versions next to each other, from a shadow run or from a replay. */
export interface Compared {
  candidate: number;
  /** The one that decided. A replay can cover several, so it has no number there. */
  live: string;
  /** No version was live, so there is nothing that the candidate could disagree with. */
  alone: boolean;
  payments: number;
  both: Counted;
  onlyLive: Counted;
  onlyCandidate: Counted;
  neither: Counted;
  changes: Change[];
}

const ORDER = ['APPROVE', 'REVIEW', 'DECLINE'];

export function ofShadow(
  view: ComparisonView,
  livePoints: number | undefined,
  candidatePoints: number | undefined,
): Compared {
  const live = view.live === null ? 'no version' : `v${String(view.live)}`;
  return {
    candidate: view.candidate,
    live,
    alone: view.live === null,
    payments: view.payments,
    both: view.both,
    onlyLive: view.onlyLive,
    onlyCandidate: view.onlyCandidate,
    neither: view.neither,
    changes: view.transitions.map((transition) => ({
      from: transition.from,
      to: transition.to,
      payments: transition.onlyLive + transition.onlyCandidate + transition.both,
      disagreed: transition.onlyLive + transition.onlyCandidate,
      why: why(transition, live, `v${String(view.candidate)}`, livePoints, candidatePoints),
    })),
  };
}

function why(
  matched: { onlyLive: number; onlyCandidate: number; both: number },
  live: string,
  candidate: string,
  livePoints: number | undefined,
  candidatePoints: number | undefined,
): string {
  const kinds: string[] = [];
  const one = Object.values(matched).filter((payments) => payments > 0).length === 1;
  const them = (payments: number) => (one ? '' : `in ${count(payments)} `);
  if (matched.onlyLive > 0) {
    kinds.push(`${them(matched.onlyLive)}only ${live} matched${points(livePoints, 'less')}`);
  }
  if (matched.onlyCandidate > 0) {
    kinds.push(`${them(matched.onlyCandidate)}only ${candidate} matched${points(candidatePoints, 'more')}`);
  }
  if (matched.both > 0) {
    kinds.push(`${them(matched.both)}both matched, with other points`);
  }
  const text = `${kinds.join('; ')}.`;
  return text.charAt(0).toUpperCase() + text.slice(1);
}

function points(value: number | undefined, direction: string): string {
  return value === undefined ? '' : `, ${many(value, 'point')} ${direction}`;
}

/** The report counts outcomes as "REVIEW>APPROVE". */
export function ofReplay(version: number, report: ReplayReport): Compared | undefined {
  const comparison = report.comparison;
  if (comparison === null) return undefined;
  const changes = Object.entries(comparison.outcomes)
    .map(([key, payments]) => {
      const [from = '', to = ''] = key.split('>');
      return { from, to, payments, why: '' };
    })
    .filter((change) => change.from !== change.to && change.payments > 0)
    .sort((a, b) => b.payments - a.payments);
  const { both, onlyLive, onlyCandidate, neither } = comparison;
  return {
    candidate: version,
    live: 'the live version',
    alone: false,
    payments: [both, onlyLive, onlyCandidate, neither].reduce((sum, part) => sum + part.payments, 0),
    both,
    onlyLive,
    onlyCandidate,
    neither,
    changes,
  };
}

export function changed(compared: Compared): number {
  return compared.changes.reduce((sum, change) => sum + change.payments, 0);
}

export function disagreements(compared: Compared): number {
  return compared.onlyLive.payments + compared.onlyCandidate.payments;
}

/** How many of the changed outcomes are disagreements, if that was counted. */
export function amongDisagreements(compared: Compared): number | undefined {
  return compared.changes.reduce<number | undefined>(
    (sum, { disagreed }) => (sum === undefined || disagreed === undefined ? undefined : sum + disagreed),
    0,
  );
}

/** How many would have got a milder outcome, and how many a stricter one. */
export function direction(compared: Compared): { milder: number; stricter: number } {
  const stricter = compared.changes
    .filter((change) => ORDER.indexOf(change.to) > ORDER.indexOf(change.from))
    .reduce((sum, change) => sum + change.payments, 0);
  return { stricter, milder: changed(compared) - stricter };
}

/** One line for a confirmation. If the live version of then comes back, "milder" would be the wrong way around. */
export function effect(compared: Compared, back = false): string {
  const all = changed(compared);
  if (compared.payments === 0) return 'The shadow run has not seen a payment yet.';
  if (all === 0) return `In the shadow run, all ${count(compared.payments)} payments kept their outcome.`;
  if (back) {
    return `In the shadow run, these two versions gave ${count(all)} of ${count(compared.payments)} payments a different outcome.`;
  }
  const { milder, stricter } = direction(compared);
  const which =
    milder === 0
      ? 'all of them a stricter one'
      : stricter === 0
        ? 'all of them a milder one'
        : `${count(milder)} a milder one and ${count(stricter)} a stricter one`;
  return `In the shadow run, ${count(all)} of ${count(compared.payments)} payments would have had another outcome: ${which}.`;
}
