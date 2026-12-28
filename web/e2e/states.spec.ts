import { expect, test } from '@playwright/test';
import type { CasesView, DecisionView, RuleView, RulesetView } from '../src/api/types';
import { expectSound, open, patch, signIn } from './console';

const EMPTY: CasesView = { open: 0, items: [], next: null };

test('without a case the page says when there will be one', async ({ page }) => {
  await patch(page, '/v1/cases', () => EMPTY);
  await open(page, '/cases');
  await expect(page.getByRole('heading', { name: 'No cases yet.' })).toBeVisible();
  await expect(page.getByText('Nothing is waiting for a person.')).toBeVisible();
  await expectSound(page);
});

test('when all have a mark the page says so', async ({ page }) => {
  await page.route(
    (url) => url.pathname === '/v1/cases' && url.searchParams.get('state') !== 'ALL',
    (route) => route.fulfill({ json: EMPTY }),
  );
  await open(page, '/cases');
  await expect(page.getByRole('heading', { name: 'Every case has a mark.' })).toBeVisible();
  await expectSound(page);
});

test('what cannot be loaded can be tried again', async ({ page }) => {
  let works = false;
  await page.route('**/v1/rules', (route) => (works ? route.fallback() : route.abort()));
  await signIn(page);
  await page.goto('/rules');
  await expect(page.getByRole('heading', { name: 'The rules could not be loaded.' })).toBeVisible();
  await expectSound(page);
  works = true;
  await page.getByRole('button', { name: 'Try again' }).click();
  await expect(page.getByRole('heading', { level: 1 })).toContainText('rules');
});

test('what was loaded stays when the server is gone, and says that it is old', async ({ page }) => {
  await open(page, '/cases');
  await expect(page.getByRole('button', { name: 'Mark as fraud' })).toBeVisible();
  await page.route('**/v1/**', (route) => route.fulfill({ status: 502, body: 'bad gateway' }));
  await expect(page.getByText('Not up to date').filter({ visible: true })).toBeVisible({ timeout: 10_000 });
  await expect(page.getByRole('button', { name: 'Mark as fraud' })).toBeVisible();
  await expectSound(page);
});

test('new cases move nothing', async ({ page, isMobile }) => {
  let more = false;
  await patch<CasesView>(page, '/v1/cases', (body) => {
    const [first] = body.items;
    if (!more || !first) return body;
    const fresh = { ...first, transactionId: 'TXN-NEW', occurredAt: new Date().toISOString() };
    return { ...body, open: body.open + 1, items: [fresh, ...body.items] };
  });
  await open(page, '/cases');
  await expect(page.getByText('ran in shadow').first()).toBeVisible();
  if (isMobile) await page.getByRole('button', { name: 'All cases' }).click();
  await page.waitForTimeout(600);
  await page.evaluate(() => {
    new PerformanceObserver((list) => {
      for (const entry of list.getEntries()) Object.assign(window, { moved: entry.toJSON() as unknown });
    }).observe({ type: 'layout-shift' });
  });
  more = true;
  await expect(page.getByRole('button', { name: 'Show 1 new' })).toBeVisible({ timeout: 10_000 });
  await page.waitForTimeout(300);
  expect(await page.evaluate(() => (window as { moved?: unknown }).moved)).toBeUndefined();
  await expectSound(page);
});

test('the longest values fit', async ({ page }) => {
  const LONG = 'X'.repeat(64);
  await patch<DecisionView>(page, /^\/v1\/decisions\/TXN/, (body) => ({
    ...body,
    transactionId: LONG,
    customerId: LONG,
    cardId: LONG,
    city: 'Llanfairpwllgwyngyllgogerychwyrndrobwllllantysiliogogogoch',
    amountCents: 999_999_999_999,
    score: 100,
    outcome: 'DECLINE',
  }));
  await patch<CasesView>(page, '/v1/cases', (body) => ({
    ...body,
    open: 1_234_567,
    items: body.items.map((item) => ({
      ...item,
      amountCents: 999_999_999_999,
      city: 'Llanfairpwllgwyngyllgogerychwyrndrobwllllantysiliogogogoch',
    })),
  }));
  await open(page, '/cases');
  await expect(page.getByText(LONG).first()).toBeVisible();
  await expectSound(page);
  await page.setViewportSize({ width: 320, height: 640 });
  await expectSound(page);
});

test('long notes and names fit into the versions', async ({ page }) => {
  await patch<RuleView>(page, '/v1/rules/spending', (body) => ({
    ...body,
    versions: body.versions.map((one) => ({ ...one, note: 'W'.repeat(500), createdBy: 'n'.repeat(80) })),
  }));
  await open(page, '/rules/spending');
  await expect(page.getByText(/^WWW/).first()).toBeVisible();
  await expectSound(page);
});

test('a revision that has not reached the engines says so', async ({ page }) => {
  await patch<RulesetView>(page, '/v1/ruleset', (body) => ({ ...body, publishedAt: null }));
  await open(page, '/rules/spending');
  await expect(page.getByText('The last change is still on its way to the engines.')).toBeVisible();
});

test('a lost answer is not called a failure', async ({ page }) => {
  await page.route('**/v1/rules/velocity/versions', (route) => route.abort());
  await open(page, '/rules/velocity/new');
  await page.getByRole('button', { name: 'Save as a draft' }).click();
  await expect(page.getByText('It is not known whether the version was saved')).toBeVisible();
  await expectSound(page);

  await page.route('**/v1/replays', (route) =>
    route.request().method() === 'POST'
      ? route.fulfill({ status: 504, body: 'no answer' })
      : route.fallback(),
  );
  await page.goto('/replays/new');
  await page.getByRole('button', { name: 'Start the replay' }).click();
  await expect(page.getByText('It is not known whether the replay started')).toBeVisible();
  await expectSound(page);
});

test('a confirmation waits for the numbers of the shadow run', async ({ page }) => {
  let send: () => void = () => undefined;
  const held = new Promise<void>((resolve) => (send = resolve));
  await page.route(/\/comparison(\?|$)/, async (route) => {
    await held;
    await route.continue();
  });
  await signIn(page);
  await page.goto('/rules/spending');
  await page.getByRole('button', { name: 'Activate v2' }).click();
  const dialog = page.getByRole('alertdialog');
  await expect(dialog).toContainText('Looking for what the shadow run has counted.');
  send();
  await expect(dialog).toContainText('payments would have had another outcome');
});
