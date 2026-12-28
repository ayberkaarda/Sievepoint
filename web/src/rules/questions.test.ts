import type { Compared } from '../words/comparison';
import { travel } from '../test/rule';
import { pairs, question } from './questions';

const NOTHING = { payments: 0, fraud: 0 };
const COMPARED: Compared = {
  live: 'v4',
  candidate: 5,
  alone: false,
  payments: 184_220,
  both: NOTHING,
  onlyLive: { payments: 50, fraud: 2 },
  onlyCandidate: { payments: 18, fraud: 17 },
  neither: NOTHING,
  changes: [
    { from: 'REVIEW', to: 'APPROVE', payments: 50, disagreed: 50, why: '' },
    { from: 'APPROVE', to: 'REVIEW', payments: 18, disagreed: 18, why: '' },
  ],
};

describe('The question before a change', () => {
  it('shows both versions next to each other, with what is counted', () => {
    const ask = question('activate', travel(), 5, COMPARED);
    expect(ask.title).toBe('Activate impossible travel v5?');
    expect(ask.lines.map((line) => [line.value, line.then])).toEqual([
      ['900 km/h', '800 km/h'],
      ['100 km', '150 km'],
      ['35', '35'],
    ]);
    expect(ask.effect).toBe(
      'In the shadow run, 68 of 184,220 payments would have had another outcome: 50 a milder one and 18 a stricter one.',
    );
    expect([ask.keep, ask.yes]).toEqual(['Keep v4', 'Activate v5']);
  });

  it('does not use the numbers of another pair of versions', () => {
    const ask = question('roll-back', travel(), 2, COMPARED);
    expect(ask.yes).toBe('Roll back to v2');
    expect(ask.effect).toContain('so nobody has counted how many outcomes would change');
  });

  it('does not call the way back milder or stricter, because the numbers are about the way there', () => {
    const now = travel({ liveVersion: 5, shadowVersion: null, rollBackTo: 4 });
    expect(question('roll-back', now, 4, COMPARED).effect).toBe(
      'In the shadow run, these two versions gave 68 of 184,220 payments a different outcome.',
    );
  });

  it('says whose comparison ends when another version goes in shadow', () => {
    expect(question('shadow', travel(), 2, COMPARED).effect).toContain('It takes the place of v5');
  });

  it('does not say that nobody has counted while the numbers are on their way', () => {
    expect(question('activate', travel(), 5, 'waiting').effect).toBe(
      'Looking for what the shadow run has counted.',
    );
  });

  it('does not say that nobody has counted when the numbers could not be loaded', () => {
    expect(question('activate', travel(), 5, 'unknown').effect).toBe(
      'What the shadow run has counted could not be loaded.',
    );
  });

  it('looks for a shadow run of the two versions in both directions', () => {
    const ran = [{ from: '2026-12-01T09:00:00Z', until: null }];
    const now = travel({
      versions: travel().versions.map((one) => (one.version === 2 ? one : { ...one, shadowPeriods: ran })),
    });
    expect(pairs('activate', now, 5)).toEqual([
      [5, 4],
      [4, 5],
    ]);
    expect(pairs('roll-back', now, 2)).toEqual([[4, 2]]);
    expect(pairs('activate', { ...now, liveVersion: null }, 5)).toEqual([[5, null]]);
    expect(pairs('shadow', now, 2)).toEqual([]);
  });

  it('uses the numbers of a version that ran while nothing was live', () => {
    const alone = { ...COMPARED, live: 'no version', alone: true };
    expect(question('activate', travel({ liveVersion: null }), 5, alone).effect).toContain('68 of 184,220');
  });

  it('works when nothing is live', () => {
    const ask = question('activate', travel({ liveVersion: null }), 5, undefined);
    expect(ask.now).toBe('Nothing live');
    expect(ask.lines[0]?.value).toBe('not asked');
    expect(ask.keep).toBe('Cancel');
  });
});
