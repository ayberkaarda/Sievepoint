import type { RuleView, VersionView } from '../api/types';

export function version(number: number, change: Partial<VersionView> = {}): VersionView {
  return {
    version: number,
    points: 35,
    parameters: { overKmh: '900', fromKm: '100' },
    note: '',
    createdBy: 'ana',
    createdAt: '2026-12-01T09:00:00Z',
    status: 'DRAFT',
    periods: [],
    shadowPeriods: [],
    ...change,
  };
}

/** Version 4 is live, version 5 in shadow, and version 2 was live before. */
export function travel(change: Partial<RuleView> = {}): RuleView {
  return {
    revision: 7,
    id: 'impossible-travel',
    kind: 'TRAVEL',
    description: '',
    liveVersion: 4,
    shadowVersion: 5,
    rollBackTo: 2,
    versions: [
      version(5, { status: 'SHADOW', parameters: { overKmh: '800', fromKm: '150' } }),
      version(4, { status: 'LIVE' }),
      version(2, { status: 'RETIRED', points: 30 }),
    ],
    ...change,
  };
}
