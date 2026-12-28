import { TestBed } from '@angular/core/testing';
import { Api } from '../api/api';
import type { CaseItem, CasesView } from '../api/types';
import { CaseList, PAGE } from './case-list';

const START = Date.parse('2026-12-28T12:00:00Z');

function item(number: number, verdict: CaseItem['verdict'] = null): CaseItem {
  return {
    transactionId: `TXN-${String(number)}`,
    customerId: 'CUS-1',
    matched: ['amount'],
    occurredAt: new Date(START + number * 60_000).toISOString(),
    amountCents: 1000 + number,
    city: 'Vienna',
    outcome: 'REVIEW',
    score: 40,
    verdict,
    version: verdict === null ? 0 : 1,
  };
}

/** From the newest to the oldest, as the API sends them. */
function items(newest: number, oldest: number): CaseItem[] {
  return Array.from({ length: newest - oldest + 1 }, (_, i) => item(newest - i));
}

describe('The list of cases', () => {
  let answer: CasesView;
  let list: CaseList;
  const cases = vi.fn(() => Promise.resolve(answer));
  const ids = () => list.page().map((one) => one.transactionId);

  beforeEach(async () => {
    vi.useFakeTimers();
    cases.mockClear();
    answer = { open: 50, items: items(100, 51), next: 'more' };
    TestBed.configureTestingModule({
      providers: [
        CaseList,
        {
          provide: Api,
          useValue: {
            cases,
            case: (id: string) => Promise.resolve({ transactionId: id, verdict: 'FRAUD', version: 1 }),
          },
        },
      ],
    });
    list = TestBed.inject(CaseList);
    await list.load('OPEN');
  });
  afterEach(() => {
    TestBed.resetTestingModule();
    vi.useRealTimers();
  });

  it('does not move when new cases arrive, and shows them when somebody asks', async () => {
    const before = ids();
    answer = { open: 52, items: items(102, 53), next: 'more' };
    await vi.advanceTimersByTimeAsync(5_000);
    expect(ids()).toEqual(before);
    expect(list.fresh()).toBe(2);
    expect(list.open()).toBe(52);

    await list.load();
    expect(ids()[0]).toBe('TXN-102');
    expect(list.fresh()).toBe(0);
  });

  it('keeps the place of a case that somebody else has marked', async () => {
    answer = {
      open: 49,
      items: items(100, 50).filter((one) => one.transactionId !== 'TXN-98'),
      next: 'more',
    };
    await vi.advanceTimersByTimeAsync(5_000);
    expect(ids()[2]).toBe('TXN-98');
    expect(list.page()[2]?.verdict).toBe('FRAUD');
  });

  it('turns the page and loads more when it needs them', async () => {
    for (let i = 0; i < 4; i++) await list.older();
    expect(list.range()).toEqual({ from: 41, to: 50, total: 50 });
    expect(list.last()).toBe(false);
    answer = { open: 55, items: items(50, 46), next: null };
    await list.older();
    expect(ids()).toEqual(items(50, 46).map((one) => one.transactionId));
    expect(list.last()).toBe(true);
    list.newer();
    expect(list.page()).toHaveLength(PAGE);
  });

  it('finds the next open case, also above the one that was read', async () => {
    list.put({ transactionId: 'TXN-99', verdict: 'FRAUD', version: 1 });
    expect((await list.nextOpen('TXN-100'))?.transactionId).toBe('TXN-98');
    answer = { open: 0, items: [], next: null };
    expect((await list.nextOpen('TXN-51'))?.transactionId).toBe('TXN-100');
  });

  it('ignores an older answer about a mark', () => {
    list.put({ transactionId: 'TXN-100', verdict: 'FRAUD', version: 3 });
    list.put({ transactionId: 'TXN-100', verdict: null, version: 2 });
    expect(list.page()[0]?.verdict).toBe('FRAUD');
  });

  it('does not begin again when somebody signs out while an older page is on its way', async () => {
    items(100, 51).forEach(({ transactionId }) => {
      list.put({ transactionId, verdict: 'FRAUD', version: 1 });
    });
    let send: (view: CasesView) => void = () => undefined;
    cases.mockReturnValueOnce(new Promise((resolve) => (send = resolve)));
    const next = list.nextOpen('TXN-51');
    TestBed.resetTestingModule();
    cases.mockClear();
    send({ open: 0, items: [], next: null });
    expect(await next).toBeUndefined();
    await vi.advanceTimersByTimeAsync(20_000);
    expect(cases).not.toHaveBeenCalled();
  });

  it('asks for nothing after the page was left', async () => {
    TestBed.resetTestingModule();
    cases.mockClear();
    await vi.advanceTimersByTimeAsync(20_000);
    expect(cases).not.toHaveBeenCalled();
  });
});
