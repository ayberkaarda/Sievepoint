import AxeBuilder from '@axe-core/playwright';
import { type APIRequestContext, expect, type Locator, type Page } from '@playwright/test';
import { CONSOLE } from './address';

/** It must not get into the report: not with a trace, not with a step that names it, not with a failed comparison. */
export const KEY = process.env['SIEVEPOINT_ADMIN_KEY'] ?? 'demo-admin-key-change-me-0123456789';

/** Puts a key where the console looks for it. A page or a frame from elsewhere does not get it. */
export async function signIn(page: Page, key = KEY) {
  await page.addInitScript(
    ([origin, value]) => {
      if (location.origin === origin) sessionStorage.setItem('sievepoint.key', value);
    },
    [new URL(CONSOLE).origin, key] as const,
  );
}

/**
 * Sends a key with the form of a field. The step of fill() would show it in the report, and so would the description of
 * the page that a failed test leaves there, so the field is empty again at once.
 */
export async function send(field: Locator, key: string) {
  await field.evaluate((input: HTMLInputElement, value) => {
    input.value = value;
    input.form?.requestSubmit();
    input.value = '';
  }, key);
}

/** Opens a page for somebody who has signed in, and waits until it is there. */
export async function open(page: Page, path: string, key = KEY) {
  await signIn(page, key);
  await page.goto(path);
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
}

export async function call<T>(request: APIRequestContext, method: string, path: string, data?: object) {
  const headers = { Authorization: `Bearer ${KEY}` };
  // The key goes to the console and not to where an answer may point.
  const response = await request.fetch(path, { method, headers, data, maxRedirects: 0 });
  expect(response.ok(), `${method} ${path}: ${response.status()}`).toBe(true);
  return (response.status() === 204 ? undefined : await response.json()) as T;
}

/** A key that is revoked after the test. */
export async function withKey(
  request: APIRequestContext,
  role: 'READER' | 'ANALYST',
  work: (key: { id: string; secret: string }) => Promise<void>,
) {
  const key = await call<{ id: string; secret: string }>(request, 'POST', '/v1/keys', {
    name: `browser test ${role.toLowerCase()}`,
    role,
  });
  try {
    await work(key);
  } finally {
    // It may be gone already, if that is what the test is about.
    await request.delete(`/v1/keys/${key.id}`, {
      headers: { Authorization: `Bearer ${KEY}` },
      maxRedirects: 0,
    });
  }
}

/** Changes what the service answers to GET, for states that the demo does not have. */
export async function patch<T>(page: Page, path: string | RegExp, change: (body: T) => T) {
  await page.route(
    (url) => (typeof path === 'string' ? url.pathname === path : path.test(url.pathname)),
    async (route) => {
      if (route.request().method() !== 'GET') return route.fallback();
      const response = await route.fetch();
      await route.fulfill({ response, json: change((await response.json()) as T) });
    },
  );
}

/** Fails a test when the browser complains, for example about the Content Security Policy. */
export function complaints(page: Page): string[] {
  const all: string[] = [];
  page.on('console', (message) => {
    if (['error', 'warning'].includes(message.type())) all.push(message.text());
  });
  page.on('pageerror', (error) => all.push(error.message));
  return all;
}

/** No violations, nothing to scroll sideways, and on a phone everything is large enough for a finger. */
export async function expectSound(page: Page) {
  // Colours are measured, so nothing may be half there.
  await page.evaluate(() => Promise.allSettled(document.getAnimations().map(({ finished }) => finished)));
  const { violations } = await new AxeBuilder({ page }).analyze();
  expect(violations.map(({ id, nodes }) => `${id}: ${nodes.map(({ html }) => html).join('\n')}`)).toEqual([]);

  const { width } = page.viewportSize() ?? { width: 0 };
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
  if (width <= 640) expect(await page.evaluate(smallTargets)).toEqual([]);
}

/** Buttons, links and fields that are lower than 44 px. */
function smallTargets() {
  return [...document.querySelectorAll('button, a, input, select, label:has(input)')]
    .filter((element) => {
      const { width, height } = element.getBoundingClientRect();
      if (width <= 1 || height <= 1 || element.closest('.hidden')) return false;
      // A link in a sentence may be as high as its line, and a button in a label counts with it.
      if (element.tagName === 'A' && element.closest('p, td, th')) return false;
      if (element.tagName === 'INPUT' && element.closest('label')) return false;
      return height < 43.5;
    })
    .map((element) => element.outerHTML.slice(0, 120));
}
