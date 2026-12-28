import type { Kind, Parameters } from '../api/types';
import { count, euro, many, parse, times } from './number';
import { window } from './time';

const number = (parameters: Parameters, name: string) => Number(parameters[name] ?? 0);

/** When a version matches, in one line: "Over 900 km/h, from 100 km" */
export function summary(kind: Kind, parameters: Parameters): string {
  const value = (name: string) => number(parameters, name);
  switch (kind) {
    case 'AMOUNT':
      return `Over ${euro(value('overCents'))}`;
    case 'VELOCITY':
      return `${least(parameters)} or more in ${window(value('windowSeconds'))}`;
    case 'TRAVEL':
      return `Over ${count(value('overKmh'))} km/h, ${value('fromKm') === 0 ? 'any distance' : `from ${count(value('fromKm'))} km`}`;
    case 'NEW_DEVICE':
      return value('newForSeconds') === 0
        ? 'The first payment with a device'
        : `A device first seen within ${window(value('newForSeconds'))}`;
    case 'SPENDING':
      return `${times(value('atLeastPercent'))}× the usual amount or more, after ${many(value('minPayments'), 'payment')}`;
    case 'SHARED_DEVICE':
      return `${count(value('customers'))} or more customers in ${window(value('windowSeconds'))}`;
  }
}

function least(parameters: Parameters): string {
  const value = number(parameters, 'atLeast');
  return parameters['measure'] === 'SUM_CENTS' ? euro(value) : many(value, 'payment');
}

export interface Line {
  label: string;
  value: string;
}

/** The same as a table, so that two versions can be read next to each other. */
export function lines(kind: Kind, points: number, parameters: Parameters): Line[] {
  const value = (name: string) => number(parameters, name);
  const when: Line[] = (() => {
    switch (kind) {
      case 'AMOUNT':
        return [{ label: 'Amount over', value: euro(value('overCents')) }];
      case 'VELOCITY':
        return [
          { label: 'At least', value: least(parameters) },
          { label: 'Within', value: window(value('windowSeconds')) },
        ];
      case 'TRAVEL':
        return [
          { label: 'Faster than', value: `${count(value('overKmh'))} km/h` },
          {
            label: 'Shortest trip',
            value: value('fromKm') === 0 ? 'any distance' : `${count(value('fromKm'))} km`,
          },
        ];
      case 'NEW_DEVICE':
        return [
          {
            label: 'A device is new for',
            value: value('newForSeconds') === 0 ? 'one payment' : window(value('newForSeconds')),
          },
        ];
      case 'SPENDING':
        return [
          { label: 'At least', value: `${times(value('atLeastPercent'))}× the usual` },
          { label: 'Usual is known after', value: many(value('minPayments'), 'payment') },
        ];
      case 'SHARED_DEVICE':
        return [
          { label: 'At least', value: many(value('customers'), 'customer') },
          { label: 'Within', value: window(value('windowSeconds')) },
        ];
    }
  })();
  return [...when, { label: 'Points', value: String(points) }];
}

/** A number that somebody can type. The API has whole numbers in cents, seconds and percent. */
export interface Field {
  name: string;
  label: string;
  unit: string;
  hint: string;
  /** How many of the unit of the API are in one of this unit. */
  factor: number;
  lowest: number;
  highest: number;
}

export const POINTS: Field = {
  name: 'points',
  label: 'Points',
  unit: 'points',
  hint: 'What a payment gets if the rule matches',
  factor: 1,
  lowest: 1,
  highest: 100,
};

/** The limits are those of the domain (Condition), which checks them again. */
export function fields(kind: Kind, parameters: Parameters): Field[] {
  const LONGEST = 24 * 60 * 60;
  switch (kind) {
    case 'AMOUNT':
      return [
        {
          name: 'overCents',
          label: 'Amount over',
          unit: 'euros',
          hint: 'Exactly this amount does not match',
          factor: 100,
          lowest: 1,
          highest: 100_000_000,
        },
      ];
    case 'VELOCITY': {
      const sum = parameters['measure'] === 'SUM_CENTS';
      return [
        {
          name: 'atLeast',
          label: 'At least',
          unit: sum ? 'euros' : 'payments',
          hint: 'This payment included',
          factor: sum ? 100 : 1,
          lowest: 2,
          highest: sum ? 100_000_000 : 1_000,
        },
        {
          name: 'windowSeconds',
          label: 'Within',
          unit: 'minutes',
          hint: '24 hours at most, which is 1,440 minutes',
          factor: 60,
          lowest: 1,
          highest: LONGEST,
        },
      ];
    }
    case 'TRAVEL':
      return [
        {
          name: 'overKmh',
          label: 'Faster than',
          unit: 'km/h',
          hint: 'An airliner flies at about 900',
          factor: 1,
          lowest: 50,
          highest: 10_000,
        },
        {
          name: 'fromKm',
          label: 'Shortest trip',
          unit: 'km',
          hint: 'Shorter ones do not count. 0 is any distance',
          factor: 1,
          lowest: 0,
          highest: 20_000,
        },
      ];
    case 'NEW_DEVICE':
      return [
        {
          name: 'newForSeconds',
          label: 'A device is new for',
          unit: 'minutes',
          hint: 'After its first payment. 0 is only the first one',
          factor: 60,
          lowest: 0,
          highest: LONGEST,
        },
      ];
    case 'SPENDING':
      return [
        {
          name: 'atLeastPercent',
          label: 'At least',
          unit: 'times the usual amount',
          hint: 'Usual is the mean of the 30 days before',
          factor: 100,
          lowest: 101,
          highest: 100_000,
        },
        {
          name: 'minPayments',
          label: 'Usual is known after',
          unit: 'payments',
          hint: 'With fewer in 30 days the rule is not asked',
          factor: 1,
          lowest: 1,
          highest: 1_000,
        },
      ];
    case 'SHARED_DEVICE':
      return [
        {
          name: 'customers',
          label: 'At least',
          unit: 'customers',
          hint: 'With the same device',
          factor: 1,
          lowest: 2,
          highest: 1_000,
        },
        {
          name: 'windowSeconds',
          label: 'Within',
          unit: 'minutes',
          hint: '24 hours at most, which is 1,440 minutes',
          factor: 60,
          lowest: 1,
          highest: LONGEST,
        },
      ];
  }
}

/** What stands in the field at the beginning. */
export function typed(field: Field, raw: string | number | undefined): string {
  return raw === undefined ? '' : String(Number((Number(raw) / field.factor).toFixed(4)));
}

/** What the API gets, or what is wrong. */
export function read(field: Field, text: string): { raw: number } | { problem: string } {
  const value = parse(text);
  const raw = value === undefined ? Number.NaN : Math.round(value * field.factor);
  if (value === undefined || Math.abs(raw - value * field.factor) > 0.01) {
    return { problem: field.factor === 1 ? 'A whole number, please.' : 'A number like 12 or 1.5, please.' };
  }
  if (raw < field.lowest || raw > field.highest) {
    const [from, to] = [field.lowest, field.highest].map((limit) => amount(limit / field.factor));
    return { problem: `Between ${String(from)} and ${String(to)}, please.` };
  }
  return { raw };
}

function amount(value: number): string {
  return Number.isInteger(value) ? count(value) : String(Number(value.toFixed(2)));
}
