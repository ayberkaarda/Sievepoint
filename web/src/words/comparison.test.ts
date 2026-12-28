import type { ComparisonView, ReplayReport } from '../api/types';
import {
  amongDisagreements,
  changed,
  direction,
  disagreements,
  effect,
  ofReplay,
  ofShadow,
} from './comparison';

const VIEW: ComparisonView = {
  ruleId: 'impossible-travel',
  candidate: 5,
  live: 4,
  payments: 184_220,
  both: { payments: 312, fraud: 274 },
  onlyLive: { payments: 58, fraud: 2 },
  onlyCandidate: { payments: 21, fraud: 17 },
  neither: { payments: 183_829, fraud: 13 },
  transitions: [
    { from: 'REVIEW', to: 'APPROVE', onlyLive: 41, onlyCandidate: 0, both: 0 },
    { from: 'APPROVE', to: 'REVIEW', onlyLive: 0, onlyCandidate: 14, both: 0 },
    { from: 'DECLINE', to: 'REVIEW', onlyLive: 9, onlyCandidate: 0, both: 0 },
    { from: 'REVIEW', to: 'DECLINE', onlyLive: 0, onlyCandidate: 3, both: 1 },
  ],
  examples: [],
};

describe('a comparison', () => {
  const compared = ofShadow(VIEW, 35, 35);

  it('adds up what would have changed', () => {
    expect(changed(compared)).toBe(68);
    expect(disagreements(compared)).toBe(79);
    expect(amongDisagreements(compared)).toBe(67);
    expect(direction(compared)).toEqual({ milder: 50, stricter: 18 });
  });

  it('has four parts that make the whole', () => {
    const parts = [compared.both, compared.onlyLive, compared.onlyCandidate, compared.neither];
    expect(parts.reduce((sum, part) => sum + part.payments, 0)).toBe(compared.payments);
  });

  it('says which version matched', () => {
    expect(compared.changes.map((change) => change.why)).toEqual([
      'Only v4 matched, 35 points less.',
      'Only v5 matched, 35 points more.',
      'Only v4 matched, 35 points less.',
      'In 3 only v5 matched, 35 points more; in 1 both matched, with other points.',
    ]);
  });

  it('fits into one line', () => {
    expect(effect(compared)).toBe(
      'In the shadow run, 68 of 184,220 payments would have had another outcome: 50 a milder one and 18 a stricter one.',
    );
    expect(effect({ ...compared, changes: [] })).toBe(
      'In the shadow run, all 184,220 payments kept their outcome.',
    );
    expect(effect({ ...compared, payments: 0 })).toBe('The shadow run has not seen a payment yet.');
  });

  it('can be about a rule that was not live', () => {
    const compared = ofShadow({ ...VIEW, live: null }, undefined, 35);
    expect([compared.live, compared.alone]).toEqual(['no version', true]);
  });
});

describe('the comparison of a replay', () => {
  const none = { payments: 0, fraud: 0 };
  const report: ReplayReport = {
    payments: 100,
    identical: 100,
    different: [],
    digest: 'a',
    replayDigest: 'a',
    complete: true,
    comparison: {
      both: { payments: 5, fraud: 4 },
      onlyLive: { payments: 3, fraud: 0 },
      onlyCandidate: none,
      neither: { payments: 92, fraud: 1 },
      outcomes: { 'REVIEW>APPROVE': 2, 'DECLINE>REVIEW': 1 },
    },
  };

  it('reads the changes from the report', () => {
    const compared = ofReplay(2, report);
    expect(compared?.payments).toBe(100);
    expect(compared?.changes.map(({ from, to, payments }) => [from, to, payments])).toEqual([
      ['REVIEW', 'APPROVE', 2],
      ['DECLINE', 'REVIEW', 1],
    ]);
  });

  it('does not say which of the changes were disagreements, because nobody has counted that', () => {
    const compared = ofReplay(2, report);
    expect(compared && amongDisagreements(compared)).toBeUndefined();
  });

  it('is missing if no version was given', () => {
    expect(ofReplay(2, { ...report, comparison: null })).toBeUndefined();
  });
});
