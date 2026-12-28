import { day, exactClock, moment, period, periods, span, window, windowInWords } from './time';

const NOW = new Date('2026-12-28T15:00:00Z');

describe('times', () => {
  it('are in UTC, wherever the browser is', () => {
    expect(exactClock('2026-12-28T00:05:09.123456Z')).toBe('00:05:09');
    expect(moment('2026-12-28T00:05:09Z', NOW)).toBe('00:05');
    expect(moment('2026-12-27T23:59:59Z', NOW)).toBe('27 Dec 23:59');
  });

  it('have a year only if it is another one', () => {
    expect(day('2026-01-02T00:00:00Z', NOW)).toBe('2 Jan');
    expect(day('2025-12-31T23:59:59Z', NOW)).toBe('31 Dec 2025');
  });

  it('say how long something took', () => {
    const cases: [number, string][] = [
      [0, '0 s'],
      [59.9, '59 s'],
      [104, '1 min 44 s'],
      [120, '2 min'],
      [1237, '20 min'],
      [5280, '1 h 28 min'],
      [36 * 3600, '36 h 0 min'],
      [12 * 86_400 + 5, '12 days'],
    ];
    for (const [seconds, text] of cases) expect(span(seconds)).toBe(text);
  });

  it('name the window of a rule', () => {
    expect([600, 3600, 86_400, 90].map(windowInWords)).toEqual([
      '10 minutes',
      '1 hour',
      '24 hours',
      '90 seconds',
    ]);
    expect([600, 86_400, 90].map(window)).toEqual(['10 min', '24 h', '90 s']);
  });

  it('say when a version was live', () => {
    const text = (from: string, until: string | null) => period({ from, until }, NOW);
    expect(text('2026-12-28T14:40:00Z', null)).toBe('from 14:40');
    expect(text('2026-12-28T04:03:46.05Z', '2026-12-28T04:03:46.09Z')).toBe('04:03 for less than a minute');
    expect(text('2026-12-28T04:03:00Z', '2026-12-28T09:10:00Z')).toBe('28 Dec 04:03 to 09:10');
    expect(text('2026-12-26T22:00:00Z', '2026-12-28T01:00:00Z')).toBe('26 Dec 22:00 to 28 Dec 01:00');
    expect(text('2026-06-09T10:00:00Z', '2026-06-11T12:00:00Z')).toBe('9 to 11 Jun');
    expect(text('2026-04-14T10:00:00Z', '2026-06-09T12:00:00Z')).toBe('14 Apr to 9 Jun');
  });

  it('do not list a hundred periods', () => {
    const three = ['2026-03-02', '2026-06-09', '2026-12-01'].map((date) => ({
      from: `${date}T00:00:00Z`,
      until: `${date}T10:00:00Z`,
    }));
    expect(periods(three, NOW)).toBe('1 earlier time, 9 Jun 00:00 to 10:00, 1 Dec 00:00 to 10:00');
    expect(periods([], NOW)).toBe('');
  });

  it('say that a version is live again', () => {
    const back = [
      { from: '2026-12-28T04:00:00Z', until: '2026-12-28T05:00:00Z' },
      { from: '2026-12-28T06:00:00Z', until: null },
    ];
    expect(periods(back, NOW)).toBe('28 Dec 04:00 to 05:00, and again from 06:00');
  });
});
