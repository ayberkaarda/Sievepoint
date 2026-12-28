import type { Kind, Parameters, ResultView } from '../api/types';
import {
  alertSentence,
  lateness,
  lead,
  otherCustomers,
  sentence,
  withoutMatch,
  type Part,
} from './sentences';

const result = (facts: Record<string, string>, status = 'MATCHED'): ResultView => ({
  ruleId: 'some-rule',
  version: 1,
  points: 10,
  status,
  facts,
});

/** The recorded values in brackets. */
const marked = (parts: Part[]) =>
  parts.map((part) => (part.recorded ? `[${part.text}]` : part.text)).join('');

const SENTENCES: [Kind, Record<string, string>, Parameters, string][] = [
  ['AMOUNT', { amountCents: '135000' }, { overCents: '100000' }, 'The amount is [€1,350.00].'],
  [
    'VELOCITY',
    { payments: '7', sumCents: '1990' },
    { measure: 'COUNT', windowSeconds: '600' },
    'This was payment number [7] from the same customer in [10 minutes].',
  ],
  [
    'VELOCITY',
    { payments: '7', sumCents: '540000' },
    { measure: 'SUM_CENTS', windowSeconds: '3600' },
    'The customer paid [€5,400.00] in [1 hour], this payment included.',
  ],
  [
    'TRAVEL',
    { fromCity: 'Berlin', metres: '2312400', seconds: '5280', kmh: '1577' },
    { overKmh: '900', fromKm: '100' },
    'The customer paid in Berlin, then in Lisbon. That is [2,312 km in 1 h 28 min], or [1,577 km/h].',
  ],
  [
    'NEW_DEVICE',
    { device: 'DEV-1', knownSeconds: '0' },
    { newForSeconds: '3600' },
    'It came from [DEV-1], a device [not seen before] for this customer.',
  ],
  [
    'NEW_DEVICE',
    { device: 'DEV-1', knownSeconds: '400' },
    { newForSeconds: '3600' },
    'It came from [DEV-1], a device first seen [6 min 40 s before] for this customer.',
  ],
  [
    'SPENDING',
    { percent: '1230', usualCents: '5200' },
    { atLeastPercent: '500' },
    'The amount is [12.3 times] the usual €52.00 for this customer.',
  ],
];

describe('why a rule matched', () => {
  it.each(SENTENCES)('%s %o', (kind, facts, parameters, text) => {
    expect(marked(sentence(result(facts), { city: 'Lisbon' }, kind, parameters))).toBe(text);
  });

  it('shows the values of a kind that it does not know', () => {
    expect(marked(sentence(result({ altitude: '5' }), { city: 'Lisbon' }, undefined, undefined))).toBe(
      'The rule matched with [altitude 5].',
    );
  });

  it('does not take a value for a placeholder', () => {
    const facts = { fromCity: '{to}', metres: '900', seconds: '1', kmh: '3240' };
    expect(marked(sentence(result(facts), { city: '$& {from}' }, 'TRAVEL', {}))).toBe(
      'The customer paid in {to}, then in $& {from}. That is [900 m in 1 s], or [3,240 km/h].',
    );
  });

  it('says what was found after the decision', () => {
    const alert = {
      ruleId: 'shared-device',
      version: 1,
      revision: 3,
      facts: { device: 'DEV-X1', customers: '6', payments: '8', others: 'CUS-1 CUS-2' },
    };
    expect(marked(alertSentence(alert, 'SHARED_DEVICE', { windowSeconds: '86400' }))).toBe(
      '[DEV-X1] paid for [6 customers] within 24 hours.',
    );
    expect(otherCustomers(alert)).toEqual(['CUS-1', 'CUS-2']);
  });
});

describe('rules that did not match', () => {
  const kinds: Record<string, Kind> = { amount: 'AMOUNT', velocity: 'VELOCITY', spending: 'SPENDING' };
  const text = (results: ResultView[]) =>
    withoutMatch(
      results,
      (rule) => kinds[rule],
      () => undefined,
    );

  it('are named with what they saw', () => {
    expect(
      text([
        { ...result({ amountCents: '64000' }, 'NOT_MATCHED'), ruleId: 'amount' },
        { ...result({ payments: '1' }, 'NOT_MATCHED'), ruleId: 'velocity', version: 6 },
        { ...result({ whyNot: 'TOO_FEW_PAYMENTS' }, 'NOT_APPLICABLE'), ruleId: 'spending' },
        { ...result({ whyNot: 'ASKED_LATER' }, 'NOT_APPLICABLE'), ruleId: 'shared-device' },
      ]),
    ).toBe(
      'Checked without a match: amount v1 (€640.00), velocity v6 (1 payment). No answer possible: spending v1 (too few payments to know what is usual).',
    );
  });

  it('can be none', () => {
    expect(text([result({})])).toBe('Every rule matched.');
  });
});

describe('the payment', () => {
  it('has one sentence', () => {
    expect(lead({ amountCents: 64_000, outcome: 'REVIEW', score: 60 })).toBe(
      '€640.00 was held for review at 60 points.',
    );
    expect(lead({ amountCents: 99, outcome: 'APPROVE', score: 0 })).toBe('€0.99 was approved at 0 points.');
  });

  it('says what came of being late', () => {
    expect(lateness({ lateness: 'ON_TIME' })).toBe('Every rule used the event time.');
    expect(lateness({ lateness: 'LATE' })).toContain('inside the 5 min grace period');
    expect(lateness({ lateness: 'TOO_LATE' })).toContain('never approved without a person');
  });
});
