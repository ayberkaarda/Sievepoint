import type { ReplayRow } from '../api/types';
import { changed, ofReplay } from '../words/comparison';
import { count, many } from '../words/number';
import { ruleName, small } from '../words/text';
import { day, moment, span } from '../words/time';

/** What a replay was asked, in a few words: "Spending v2, 1 to 7 Dec" */
export function asked(row: ReplayRow, now = new Date()): string {
  const what =
    row.ruleId === null || row.version === null
      ? 'As it was decided'
      : `${ruleName(row.ruleId)} v${String(row.version)}`;
  return [what, days(row, now)].filter((text) => text !== '').join(', ');
}

/** The days that count. The end is the first moment that does not. */
export function days({ from, until }: Pick<ReplayRow, 'from' | 'until'>, now = new Date()): string {
  const last = until === null ? undefined : day(new Date(Date.parse(until) - 1).toISOString(), now);
  const first = from === null ? undefined : day(from, now);
  if (first !== undefined && last !== undefined) return first === last ? first : `${first} to ${last}`;
  if (first !== undefined) return `from ${first}`;
  return last === undefined ? '' : `until ${last}`;
}

export type Verdict = 'waiting' | 'running' | 'failed' | 'same' | 'different' | 'nothing';

export function verdict(row: ReplayRow): Verdict {
  if (row.state === 'QUEUED') return 'waiting';
  if (row.state === 'RUNNING') return 'running';
  if (row.state === 'FAILED' || row.report === null) return 'failed';
  if (row.report.payments === 0) return 'nothing';
  // The digest covers what the numbers cannot: the order and every byte.
  return row.report.identical === row.report.payments && row.report.digest === row.report.replayDigest
    ? 'same'
    : 'different';
}

/** How many outcomes the other version would have changed, if there was one and the rest came out as it was. */
function changes(row: ReplayRow): number | undefined {
  if (row.version === null || row.report === null || verdict(row) !== 'same') return undefined;
  const compared = ofReplay(row.version, row.report);
  return compared && changed(compared);
}

/** The answer to what was asked. */
export function headline(row: ReplayRow): string {
  const all = changes(row);
  if (all === undefined) return proof(row);
  const which = `${ruleName(row.ruleId ?? '')} v${String(row.version)}`;
  return all === 0
    ? `${which} would have changed nothing.`
    : `${which} would have changed ${many(all, 'outcome')}.`;
}

/** Whether the same payments got the same decisions. */
export function proof(row: ReplayRow): string {
  switch (verdict(row)) {
    case 'waiting':
      return 'The replay waits for its turn.';
    case 'running':
      return 'Deciding again.';
    case 'failed':
      return 'The replay did not finish.';
    case 'nothing':
      return 'There was no payment in this time.';
    case 'same':
      return row.report?.payments === 1
        ? 'The decision came out the same.'
        : `All ${count(row.report?.payments ?? 0)} decisions came out the same.`;
    case 'different': {
      const other = (row.report?.payments ?? 0) - (row.report?.identical ?? 0);
      return other === 0
        ? 'The two digests are different.'
        : `${count(other)} of ${many(row.report?.payments ?? 0, 'decision')} came out different.`;
    }
  }
}

/** For the list, where there is room for one or two words. */
export function short(row: ReplayRow): string {
  const all = changes(row);
  if (all !== undefined && row.report?.complete !== false) return `${count(all)} changed`;
  return {
    waiting: 'Waiting',
    running: 'Running',
    failed: 'Failed',
    same: row.report?.complete === false ? 'Same, not complete' : 'Same',
    different: 'Different',
    nothing: 'No payments',
  }[verdict(row)];
}

/** Who started it, and how long it took. */
export function about(row: ReplayRow, now = new Date()): string {
  const is = row.state === 'QUEUED' || row.state === 'RUNNING' ? 'is' : 'was';
  const which =
    row.ruleId === null || row.version === null
      ? `Every payment ${is} decided again with the rules that it had`
      : `Every payment ${is} decided again, and ${small(ruleName(row.ruleId))} v${String(row.version)} ${is} asked in place of the live version`;
  const when = days(row, now);
  const took =
    row.startedAt !== null && row.finishedAt !== null
      ? ` It took ${span((Date.parse(row.finishedAt) - Date.parse(row.startedAt)) / 1000)}.`
      : '';
  return `${which}${when === '' ? '' : `, ${when}`}. Started by ${row.createdBy}, ${moment(row.createdAt, now)}.${took}`;
}
