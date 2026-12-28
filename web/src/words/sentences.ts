import type { AlertView, DecisionView, Kind, Parameters, ResultView } from '../api/types';
import { count, euro, many, times } from './number';
import { list, ruleName, small } from './text';
import { span, windowInWords } from './time';

/** A piece of a sentence. A value that was recorded with the decision stands out. */
export interface Part {
  text: string;
  recorded: boolean;
}

/** A template in which every value was recorded: say`The amount is ${'€640.00'}.` */
function say(texts: TemplateStringsArray, ...values: string[]): Part[] {
  return texts
    .flatMap((text, i) => [
      { text, recorded: false },
      { text: values[i] ?? '', recorded: true },
    ])
    .filter((part) => part.text !== '');
}

/** Values that belong to the sentence and do not stand out are put together with it first. */
function plain(parts: Part[], values: Record<string, string>): Part[] {
  return parts.map((part) =>
    part.recorded
      ? part
      : { ...part, text: part.text.replace(/\{(\w+)\}/g, (_, name: string) => values[name] ?? '') },
  );
}

/** Why a rule matched, as somebody would say it. */
export function sentence(
  result: ResultView,
  payment: Pick<DecisionView, 'city'>,
  kind: Kind | undefined,
  parameters: Parameters | undefined,
): Part[] {
  const fact = (name: string) => Number(result.facts[name] ?? 0);
  const inWindow = windowInWords(Number(parameters?.['windowSeconds'] ?? 0));
  switch (kind) {
    case 'AMOUNT':
      return say`The amount is ${euro(fact('amountCents'))}.`;
    case 'VELOCITY':
      return parameters?.['measure'] === 'SUM_CENTS'
        ? say`The customer paid ${euro(fact('sumCents'))} in ${inWindow}, this payment included.`
        : say`This was payment number ${count(fact('payments'))} from the same customer in ${inWindow}.`;
    case 'TRAVEL': {
      const trip = `${distance(fact('metres'))} in ${span(fact('seconds'))}`;
      return plain(
        say`The customer paid in {from}, then in {to}. That is ${trip}, or ${`${count(fact('kmh'))} km/h`}.`,
        { from: result.facts['fromCity'] ?? 'another city', to: payment.city },
      );
    }
    case 'NEW_DEVICE': {
      const device = result.facts['device'] ?? '';
      return fact('knownSeconds') === 0
        ? say`It came from ${device}, a device ${'not seen before'} for this customer.`
        : say`It came from ${device}, a device first seen ${`${span(fact('knownSeconds'))} before`} for this customer.`;
    }
    case 'SPENDING':
      return plain(
        say`The amount is ${`${times(fact('percent'))} times`} the usual {usual} for this customer.`,
        {
          usual: euro(fact('usualCents')),
        },
      );
    default:
      return unknown(result);
  }
}

/** An engine can be newer than this page. Then the values are shown as they are. */
function unknown(result: ResultView): Part[] {
  const facts = Object.entries(result.facts).map(([name, value]) => `${name} ${value}`);
  return facts.length === 0 ? say`The rule matched.` : say`The rule matched with ${list(facts)}.`;
}

function distance(metres: number): string {
  return metres < 1000 ? `${count(metres)} m` : `${count(metres / 1000)} km`;
}

/** What a rule saw that did not match, in a few words. */
export function seen(result: ResultView, kind: Kind | undefined, parameters: Parameters | undefined): string {
  const fact = (name: string) => Number(result.facts[name] ?? 0);
  if (result.status === 'NOT_APPLICABLE') {
    switch (result.facts['whyNot']) {
      case 'NO_EARLIER_PAYMENT':
        return 'no earlier payment';
      case 'TOO_FEW_PAYMENTS':
        return 'too few payments to know what is usual';
      case 'TOO_LATE':
        return 'the payment came too late';
      default:
        return 'not asked';
    }
  }
  switch (kind) {
    case 'AMOUNT':
      return euro(fact('amountCents'));
    case 'VELOCITY':
      return parameters?.['measure'] === 'SUM_CENTS'
        ? euro(fact('sumCents'))
        : many(fact('payments'), 'payment');
    case 'TRAVEL':
      return fact('metres') === 0 ? 'same city' : `${count(fact('kmh'))} km/h`;
    case 'NEW_DEVICE':
      return `known for ${span(fact('knownSeconds'))}`;
    case 'SPENDING':
      return `${times(fact('percent'))}× the usual`;
    default:
      return 'no match';
  }
}

/** Rules that need other customers are asked after the decision (ADR-0012). */
export function askedLater(result: ResultView): boolean {
  return result.status === 'NOT_APPLICABLE' && result.facts['whyNot'] === 'ASKED_LATER';
}

/** "Checked without a match: velocity v1 (1 payment), amount v1 (€640.00)." */
export function withoutMatch(
  results: ResultView[],
  kindOf: (rule: string) => Kind | undefined,
  parametersOf: (rule: string, version: number) => Parameters | undefined,
): string {
  const named = (status: string) =>
    results
      .filter((result) => result.status === status && !askedLater(result))
      .map(
        (result) =>
          `${small(ruleName(result.ruleId))} v${String(result.version)} (${seen(
            result,
            kindOf(result.ruleId),
            parametersOf(result.ruleId, result.version),
          )})`,
      );
  const [missed, notAsked] = [named('NOT_MATCHED'), named('NOT_APPLICABLE')];
  if (missed.length + notAsked.length === 0) return 'Every rule matched.';
  return [
    missed.length > 0 ? `Checked without a match: ${missed.join(', ')}.` : '',
    notAsked.length > 0 ? `No answer possible: ${notAsked.join(', ')}.` : '',
  ]
    .filter((text) => text !== '')
    .join(' ');
}

/** What was found after the decision. */
export function alertSentence(
  alert: AlertView,
  kind: Kind | undefined,
  parameters: Parameters | undefined,
): Part[] {
  if (kind !== 'SHARED_DEVICE') return unknown({ ...alert, points: 0, status: 'MATCHED' });
  const customers = many(Number(alert.facts['customers'] ?? 0), 'customer');
  const parts = say`${alert.facts['device'] ?? ''} paid for ${customers} within {window}.`;
  return plain(parts, { window: windowInWords(Number(parameters?.['windowSeconds'] ?? 0)) });
}

/** The engine names five of them at most. */
export function otherCustomers(alert: AlertView): string[] {
  return (alert.facts['others'] ?? '').split(' ').filter((customer) => customer !== '');
}

const LEADS: Record<string, string> = {
  APPROVE: 'approved',
  REVIEW: 'held for review',
  DECLINE: 'declined',
};

/** "€640.00 was held for review at 60 points." */
export function lead(payment: { amountCents: number; outcome: string; score: number }): string {
  const what = LEADS[payment.outcome] ?? payment.outcome;
  return `${euro(payment.amountCents)} was ${what} at ${many(payment.score, 'point')}.`;
}

/** An outcome within a sentence. */
export function outcomeWord(outcome: string): string {
  return { APPROVE: 'approved', REVIEW: 'review', DECLINE: 'declined' }[outcome] ?? outcome;
}

/** How the times of a payment fit together. */
export function lateness(decision: Pick<DecisionView, 'lateness'>): string {
  switch (decision.lateness) {
    case 'LATE':
      return 'It came after a younger payment of this customer, but inside the 5 min grace period. Every rule used the event time.';
    case 'TOO_LATE':
      return 'It came more than 5 min after a younger payment of this customer. Rules that need the history were not asked, and such a payment is never approved without a person.';
    default:
      return 'Every rule used the event time.';
  }
}
