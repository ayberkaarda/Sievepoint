import type { Outcome } from '../api/types';

/** The scores from which on a payment is no longer approved (domain: Limits). */
export interface Limits {
  review: number;
  decline: number;
}

export const HIGHEST = 100;

export interface Band {
  name: Outcome;
  range: string;
  /** Its share of the scale, from 0 to 100. */
  share: number;
}

const range = (from: number, to: number) => (from === to ? String(from) : `${String(from)} to ${String(to)}`);

/** The scale, divided at the two limits. */
export function bands({ review, decline }: Limits): Band[] {
  return [
    { name: 'APPROVE', range: range(0, review - 1), share: review },
    { name: 'REVIEW', range: range(review, decline - 1), share: decline - review },
    { name: 'DECLINE', range: range(decline, HIGHEST), share: HIGHEST - decline },
  ];
}

/** In which of the three a score is. */
export function bandOf(score: number, { review, decline }: Limits): number {
  return score >= decline ? 2 : score >= review ? 1 : 0;
}

/** The distance to the limit that matters: "10 below the decline limit of 70" */
export function gap(score: number, limits: Limits): string {
  const { review, decline } = limits;
  switch (bandOf(score, limits)) {
    case 2:
      return score === decline
        ? `exactly at the decline limit of ${String(decline)}`
        : `${String(score - decline)} above the decline limit of ${String(decline)}`;
    case 1:
      return score === review
        ? `exactly at the review limit of ${String(review)}`
        : `${String(decline - score)} below the decline limit of ${String(decline)}`;
    default:
      return `${String(review - score)} below the review limit of ${String(review)}`;
  }
}

/** What is wrong with two limits, if anything. */
export function limitsProblem(review: number | undefined, decline: number | undefined): string | undefined {
  if (
    review === undefined ||
    decline === undefined ||
    !Number.isInteger(review) ||
    !Number.isInteger(decline)
  ) {
    return 'Both limits are whole numbers.';
  }
  if (review < 1) return 'The review limit is 1 or more.';
  if (decline > HIGHEST) return 'The decline limit is 100 at most.';
  return decline <= review ? 'The decline limit has to be above the review limit.' : undefined;
}
