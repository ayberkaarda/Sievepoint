export function capital(text: string): string {
  return text.charAt(0).toUpperCase() + text.slice(1);
}

export function small(text: string): string {
  return text.charAt(0).toLowerCase() + text.slice(1);
}

/** "a, b and c" */
export function list(items: string[]): string {
  return items.length < 2 ? items.join('') : `${items.slice(0, -1).join(', ')} and ${String(items.at(-1))}`;
}

/** The ID of a rule is its name: "impossible-travel" is "Impossible travel". */
export function ruleName(id: string): string {
  return capital(id.replaceAll('-', ' '));
}
