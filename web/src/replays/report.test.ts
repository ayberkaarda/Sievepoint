import type { ReplayReport, ReplayRow } from '../api/types';
import { about, asked, headline, short, verdict } from './report';

const NOW = new Date('2026-12-28T15:00:00Z');
const REPORT: ReplayReport = {
  payments: 456_091,
  identical: 456_091,
  different: [],
  digest: 'ea60',
  replayDigest: 'ea60',
  complete: true,
  comparison: null,
};
const ROW: ReplayRow = {
  id: 1,
  ruleId: null,
  version: null,
  from: null,
  until: null,
  state: 'DONE',
  createdBy: 'ana',
  createdAt: '2026-12-28T14:00:00Z',
  startedAt: '2026-12-28T14:00:01Z',
  finishedAt: '2026-12-28T14:00:07Z',
  attempt: 1,
  payments: 456_091,
  report: REPORT,
  error: null,
};

describe('The report of a replay', () => {
  it('says that everything came out the same', () => {
    expect(headline(ROW)).toBe('All 456,091 decisions came out the same.');
    expect(about(ROW, NOW)).toBe(
      'Every payment was decided again with the rules that it had. Started by ana, 14:00. It took 6 s.',
    );
  });

  it('never hides a difference, also if only the digests differ', () => {
    const one = { ...ROW, report: { ...REPORT, identical: 456_090, different: ['TXN-1'] } };
    expect(headline(one)).toBe('1 of 456,091 decisions came out different.');
    const digest = { ...ROW, report: { ...REPORT, replayDigest: 'ff00' } };
    expect(verdict(digest)).toBe('different');
    expect(headline(digest)).toBe('The two digests are different.');
  });

  it('says that it is not complete where only a few words fit', () => {
    expect(short({ ...ROW, report: { ...REPORT, complete: false } })).toBe('Same, not complete');
  });

  it('answers what another version would have changed', () => {
    const none = { payments: 0, fraud: 0 };
    const comparison = {
      both: none,
      onlyLive: { payments: 15, fraud: 14 },
      onlyCandidate: none,
      neither: none,
      outcomes: { 'REVIEW>APPROVE': 14 },
    };
    const row = { ...ROW, ruleId: 'impossible-travel', version: 2, report: { ...REPORT, comparison } };
    expect(headline(row)).toBe('Impossible travel v2 would have changed 14 outcomes.');
    expect(short(row)).toBe('14 changed');
    // If the proof failed, nothing else counts.
    expect(headline({ ...row, report: { ...row.report, identical: 0 } })).toContain('came out different');
  });

  it('names the days, without the first moment after them', () => {
    expect(asked({ ...ROW, from: '2026-12-01T00:00:00Z', until: '2026-12-08T00:00:00Z' }, NOW)).toBe(
      'As it was decided, 1 Dec to 7 Dec',
    );
    expect(asked({ ...ROW, from: '2026-12-01T00:00:00Z' }, NOW)).toBe('As it was decided, from 1 Dec');
  });

  it('knows the other ends', () => {
    expect(headline({ ...ROW, state: 'FAILED', report: null })).toBe('The replay did not finish.');
    expect(headline({ ...ROW, report: { ...REPORT, payments: 0, identical: 0 } })).toBe(
      'There was no payment in this time.',
    );
  });
});
