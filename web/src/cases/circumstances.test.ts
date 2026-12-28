import { provideRouter } from '@angular/router';
import { render, screen } from '@testing-library/angular';
import type { DecisionView, ResultView } from '../api/types';
import { Circumstances } from './circumstances';

const result = (version: number): ResultView => ({
  ruleId: 'spending',
  version,
  points: 0,
  status: 'NOT_MATCHED',
  facts: {},
});
const DECISION: DecisionView = {
  transactionId: 'TXN-1',
  customerId: 'CUS-1',
  cardId: 'CARD-1',
  deviceId: 'DEV-1',
  amountCents: 1000,
  currency: 'EUR',
  city: 'Vienna',
  country: 'AT',
  merchantId: 'MER-1',
  occurredAt: '2026-12-28T14:00:00Z',
  receivedAt: '2026-12-28T14:00:01Z',
  decidedAt: '2026-12-28T14:00:01Z',
  revision: 3,
  outcome: 'APPROVE',
  score: 0,
  lateness: 'ON_TIME',
  results: [result(1)],
  shadows: [{ result: result(2), score: 0, outcome: 'APPROVE' }],
};
const show = (decision: DecisionView) =>
  render(Circumstances, { inputs: { decision }, providers: [provideRouter([])] });

describe('The circumstances of a decision', () => {
  it('lead to the comparison with the version that was live then', async () => {
    await show(DECISION);
    expect(screen.getByRole('link', { name: 'Compare v1 and v2' }).getAttribute('href')).toBe(
      '/rules/spending?compare=2&beside=1',
    );
  });

  it('lead to the version alone if the rule was not live', async () => {
    await show({ ...DECISION, results: [] });
    expect(screen.getByRole('link', { name: 'Look at v2' }).getAttribute('href')).toBe(
      '/rules/spending?compare=2&beside=0',
    );
  });
});
