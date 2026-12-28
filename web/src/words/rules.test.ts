import type { Kind, Parameters } from '../api/types';
import { fields, lines, read, summary, typed } from './rules';

/** The rules of an empty installation, and the second way to measure velocity. */
const RULES: [Kind, Parameters, string][] = [
  ['AMOUNT', { overCents: '100000' }, 'Over €1,000.00'],
  ['VELOCITY', { measure: 'COUNT', atLeast: '5', windowSeconds: '600' }, '5 payments or more in 10 min'],
  [
    'VELOCITY',
    { measure: 'SUM_CENTS', atLeast: '500000', windowSeconds: '86400' },
    '€5,000.00 or more in 24 h',
  ],
  ['TRAVEL', { overKmh: '900', fromKm: '100' }, 'Over 900 km/h, from 100 km'],
  ['TRAVEL', { overKmh: '1200', fromKm: '0' }, 'Over 1,200 km/h, any distance'],
  ['NEW_DEVICE', { newForSeconds: '3600' }, 'A device first seen within 1 h'],
  ['NEW_DEVICE', { newForSeconds: '0' }, 'The first payment with a device'],
  [
    'SPENDING',
    { atLeastPercent: '350', minPayments: '5' },
    '3.5× the usual amount or more, after 5 payments',
  ],
  ['SHARED_DEVICE', { customers: '4', windowSeconds: '86400' }, '4 or more customers in 24 h'],
];

describe('rules in words', () => {
  it.each(RULES)('%s %o', (kind, parameters, text) => {
    expect(summary(kind, parameters)).toBe(text);
  });

  it.each(RULES)('the form of %s %o gives back what it got', (kind, parameters) => {
    const all = fields(kind, parameters);
    expect(
      [...all.map((field) => field.name), ...('measure' in parameters ? ['measure'] : [])].sort(),
    ).toEqual(Object.keys(parameters).sort());
    for (const field of all) {
      expect(read(field, typed(field, parameters[field.name]))).toEqual({
        raw: Number(parameters[field.name]),
      });
    }
  });

  it('puts two versions into the same lines', () => {
    const [a, b] = ['900', '800'].map((overKmh) => lines('TRAVEL', 35, { overKmh, fromKm: '0' }));
    expect(a?.map((line) => line.label)).toEqual(b?.map((line) => line.label));
    expect(a?.map((line) => line.value)).toEqual(['900 km/h', 'any distance', '35']);
  });

  it('never shows two different limits as the same one', () => {
    const [a, b] = ['501', '509'].map((atLeastPercent) =>
      lines('SPENDING', 35, { atLeastPercent, minPayments: '5' }),
    );
    expect([a?.[0]?.value, b?.[0]?.value]).toEqual(['5.01× the usual', '5.09× the usual']);
    expect(summary('SPENDING', { atLeastPercent: '505', minPayments: '5' })).toContain(
      '5.05× the usual amount',
    );
  });

  it('says what is wrong with a number', () => {
    const [kmh] = fields('TRAVEL', {});
    const [amount] = fields('AMOUNT', {});
    if (!kmh || !amount) throw new Error('no fields');
    expect(read(kmh, '900.5')).toEqual({ problem: 'A whole number, please.' });
    expect(read(kmh, '49')).toEqual({ problem: 'Between 50 and 10,000, please.' });
    expect(read(amount, 'much')).toEqual({ problem: 'A number like 12 or 1.5, please.' });
    expect(read(amount, '0')).toEqual({ problem: 'Between 0.01 and 1,000,000, please.' });
    expect(read(amount, '1,000.50')).toEqual({ raw: 100_050 });
  });
});
