import { count, many } from './number';

/** All times are in UTC, as the engine sees them. The page says so once. */

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const MINUTE = 60;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

export interface Period {
  from: string;
  until: string | null;
}

const two = (value: number) => String(value).padStart(2, '0');

/** "14:32" */
export function clock(iso: string): string {
  const at = new Date(iso);
  return `${two(at.getUTCHours())}:${two(at.getUTCMinutes())}`;
}

/** "14:32:08" */
export function exactClock(iso: string): string {
  return `${clock(iso)}:${two(new Date(iso).getUTCSeconds())}`;
}

/** "28 Dec", and with the year if it is another one than now. */
export function day(iso: string, now = new Date()): string {
  const at = new Date(iso);
  const year = at.getUTCFullYear() === now.getUTCFullYear() ? '' : ` ${String(at.getUTCFullYear())}`;
  return `${String(at.getUTCDate())} ${String(MONTHS[at.getUTCMonth()])}${year}`;
}

export function sameDay(a: string, b: string | Date): boolean {
  return new Date(a).toISOString().slice(0, 10) === new Date(b).toISOString().slice(0, 10);
}

/** "14:32" today, otherwise "28 Dec 14:32" */
export function moment(iso: string, now = new Date()): string {
  return sameDay(iso, now) ? clock(iso) : `${day(iso, now)} ${clock(iso)}`;
}

/** How long something took: "40 s", "8 min 20 s", "20 min", "1 h 28 min", "12 days" */
export function span(seconds: number): string {
  const whole = Math.max(0, Math.floor(seconds));
  if (whole < MINUTE) return `${String(whole)} s`;
  if (whole < HOUR) {
    const rest = whole % MINUTE;
    const minutes = `${String(Math.floor(whole / MINUTE))} min`;
    return whole < 10 * MINUTE && rest > 0 ? `${minutes} ${String(rest)} s` : minutes;
  }
  if (whole < 2 * DAY) {
    return `${String(Math.floor(whole / HOUR))} h ${String(Math.floor((whole % HOUR) / MINUTE))} min`;
  }
  return many(Math.floor(whole / DAY), 'day');
}

/** A window of a rule in full: "10 minutes", "24 hours" */
export function windowInWords(seconds: number): string {
  if (seconds % HOUR === 0) return many(seconds / HOUR, 'hour');
  if (seconds % MINUTE === 0) return many(seconds / MINUTE, 'minute');
  return many(seconds, 'second');
}

/** The same where there is little room: "10 min", "24 h" */
export function window(seconds: number): string {
  if (seconds % HOUR === 0) return `${count(seconds / HOUR)} h`;
  if (seconds % MINUTE === 0) return `${count(seconds / MINUTE)} min`;
  return `${count(seconds)} s`;
}

/** "from 28 Dec 14:40", "28 Dec 09:10 to 14:40", "9 to 11 Jun" */
export function period({ from, until }: Period, now = new Date()): string {
  if (until === null) return `from ${moment(from, now)}`;
  const seconds = (Date.parse(until) - Date.parse(from)) / 1000;
  if (seconds < MINUTE) return `${moment(from, now)} for less than a minute`;
  if (sameDay(from, until)) return `${day(from, now)} ${clock(from)} to ${clock(until)}`;
  if (seconds < 2 * DAY) return `${day(from, now)} ${clock(from)} to ${day(until, now)} ${clock(until)}`;
  const sameMonth = from.slice(0, 7) === until.slice(0, 7);
  return `${sameMonth ? String(new Date(from).getUTCDate()) : day(from, now)} to ${day(until, now)}`;
}

/** The newest ones, because a rule can have been live a hundred times. */
export function periods(all: Period[], now = new Date(), most = 2): string {
  const shown = all.slice(-most).map((one) => period(one, now));
  const earlier = all.length - shown.length;
  const again = all.length > 1 && all.at(-1)?.until === null ? shown.pop() : undefined;
  const past = [...(earlier > 0 ? [many(earlier, 'earlier time')] : []), ...shown].join(', ');
  return again === undefined ? past : `${past}, and again ${again}`;
}
