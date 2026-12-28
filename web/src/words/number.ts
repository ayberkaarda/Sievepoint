/** Numbers as people read them: "1,234,567". */
export function count(value: number): string {
  return Math.round(value)
    .toString()
    .replace(/\B(?=(\d{3})+(?!\d))/g, ',');
}

/** There is only one currency (domain: Payment.CURRENCY). */
export function euro(cents: number): string {
  return `€${count(Math.floor(cents / 100))}.${String(cents % 100).padStart(2, '0')}`;
}

/** "1 payment", "5 payments" */
export function many(value: number, one: string, more = `${one}s`): string {
  return `${count(value)} ${value === 1 ? one : more}`;
}

/** 500 percent is "5", and 505 is "5.05". Nothing is left out, because two limits can differ by one percent. */
export function times(percent: number): string {
  const rest = String(percent % 100)
    .padStart(2, '0')
    .replace(/0+$/, '');
  return `${count(Math.floor(percent / 100))}${rest === '' ? '' : `.${rest}`}`;
}

const NUMBER = /^(\d+|\d{1,3}(,\d{3})+)(\.\d+)?$/;

/** What somebody typed, or nothing if it is not clear which number it is ("1.000,50"). */
export function parse(text: string): number | undefined {
  const typed = text.trim();
  return NUMBER.test(typed) ? Number(typed.replaceAll(',', '')) : undefined;
}
