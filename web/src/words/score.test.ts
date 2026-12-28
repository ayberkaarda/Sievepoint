import { bandOf, bands, gap, limitsProblem } from './score';

const LIMITS = { review: 40, decline: 70 };

describe('the scale of the score', () => {
  it('has three bands that divide it at the limits', () => {
    expect(bands(LIMITS)).toEqual([
      { name: 'APPROVE', range: '0 to 39', share: 40 },
      { name: 'REVIEW', range: '40 to 69', share: 30 },
      { name: 'DECLINE', range: '70 to 100', share: 30 },
    ]);
  });

  it('works at the ends of what is allowed', () => {
    expect(bands({ review: 1, decline: 2 }).map((band) => band.range)).toEqual(['0', '1', '2 to 100']);
    expect(bands({ review: 99, decline: 100 }).map((band) => band.range)).toEqual(['0 to 98', '99', '100']);
  });

  it('has the limit in the upper band', () => {
    expect([0, 39, 40, 69, 70, 100].map((score) => bandOf(score, LIMITS))).toEqual([0, 0, 1, 1, 2, 2]);
  });

  it('says how far the limit is', () => {
    expect([0, 39, 40, 60, 70, 75].map((score) => gap(score, LIMITS))).toEqual([
      '40 below the review limit of 40',
      '1 below the review limit of 40',
      'exactly at the review limit of 40',
      '10 below the decline limit of 70',
      'exactly at the decline limit of 70',
      '5 above the decline limit of 70',
    ]);
  });

  it('refuses limits that the service would refuse', () => {
    expect(limitsProblem(40, 70)).toBeUndefined();
    expect(limitsProblem(1, 100)).toBeUndefined();
    expect(limitsProblem(undefined, 70)).toBe('Both limits are whole numbers.');
    expect(limitsProblem(0, 70)).toBe('The review limit is 1 or more.');
    expect(limitsProblem(40, 101)).toBe('The decline limit is 100 at most.');
    expect(limitsProblem(70, 70)).toBe('The decline limit has to be above the review limit.');
  });
});
