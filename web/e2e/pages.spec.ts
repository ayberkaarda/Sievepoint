import { expect, test } from '@playwright/test';
import { call, complaints, expectSound, KEY, open, send, withKey } from './console';

test('somebody signs in with a key and out again', async ({ page }) => {
  const field = page.getByLabel('API key');
  await page.goto('/rules/spending?compare=2');
  await expect(page.getByRole('heading', { name: 'Every decision shows its rule.' })).toBeVisible();
  await expect(field).toBeFocused();
  await expectSound(page);

  await field.fill('not-a-key');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByText('This key does not work.')).toBeVisible();
  await expect(field).toBeFocused();
  await expectSound(page);

  await send(field, KEY);
  await expect(page).toHaveURL('/rules/spending?compare=2');
  await page.reload();
  await expect(page.getByRole('heading', { level: 1 })).toContainText('Version');

  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page).toHaveURL('/sign-in');
  const left = await page.evaluate(() => JSON.stringify([sessionStorage, localStorage]));
  expect(left.includes(KEY), 'the key is still there').toBe(false);
  await page.goto('/');
  await expect(field).toBeVisible();
});

test('every page is sound, and the browser has nothing to complain about', async ({ page, request }) => {
  test.setTimeout(120_000);
  const said = complaints(page);
  const { items } = await call<{ items: { transactionId: string }[] }>(request, 'GET', '/v1/cases');
  const payment = items[0]?.transactionId ?? '';
  const pages = [
    '/cases',
    '/cases?show=marked',
    `/payments/${payment}`,
    '/rules',
    '/rules/spending',
    '/rules/shared-device',
    '/rules/velocity/new',
    '/replays/new',
    '/nowhere',
  ];
  for (const path of pages) {
    await test.step(path, async () => {
      await open(page, path);
      await expect(
        page.getByText('Times in UTC').filter({ visible: true }).or(page.getByText('address may')),
      ).toHaveCount(1);
      await expect(page.locator('.loading')).toHaveCount(0);
      await expectSound(page);
      // As narrow as a small phone, or as a page at 400 percent.
      const size = page.viewportSize();
      await page.setViewportSize({ width: 320, height: 640 });
      await expectSound(page);
      if (size) await page.setViewportSize(size);
    });
  }
  expect(said).toEqual([]);
});

test('a case says why it is one', async ({ page, isMobile }) => {
  await open(page, '/cases');
  await expect(page).toHaveURL(/\/cases\/TXN-/);
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(
    /€[\d,.]+ was (approved|held for review|declined) at \d+ points?\./,
  );
  await expect(page.getByText(/(APPROVE|REVIEW|DECLINE), .* (review|decline) limit/)).toBeVisible();
  await expect(page.getByText('ran in shadow').first()).toBeVisible();

  if (isMobile) await page.getByRole('button', { name: 'All cases' }).click();
  const list = page.getByLabel('List of cases');
  await expect(list.getByRole('link', { name: /€/ })).toHaveCount(10);
  const third = list.getByRole('link', { name: /€/ }).nth(2);
  const amount = (await third.textContent())?.match(/€[\d,.]+\.\d\d/)?.[0] ?? '';
  await third.click();
  await expect(page.getByRole('heading', { level: 1 })).toContainText(amount);
  if (isMobile) await expect(list).toBeHidden();
  else await expect(third).toHaveAttribute('aria-current', 'true');
});

test('the list has pages and filters', async ({ page, isMobile }) => {
  await open(page, '/cases');
  if (isMobile) await page.getByRole('button', { name: 'All cases' }).click();
  const list = page.getByLabel('List of cases');
  await expect(list.getByText(/^1 to 10 of/)).toBeVisible();
  for (let i = 0; i < 5; i++) await list.getByRole('button', { name: 'Older' }).click();
  await expect(list.getByText(/^51 to 60 of/)).toBeVisible();
  await list.getByRole('button', { name: 'Newer' }).click();
  await expect(list.getByText(/^41 to 50 of/)).toBeVisible();

  await list.getByRole('link', { name: 'Marked', exact: true }).click();
  await expect(page).toHaveURL(/show=marked/);
  if (isMobile) await expect(list).toBeVisible();
  await expect(list.getByText(/^Marked (fraud|legitimate)$/).first()).toBeVisible();
  await expect(list.getByText(/^(APPROVE|REVIEW|DECLINE)$/)).toHaveCount(0);
});

test('a comparison says what would change and who was right', async ({ page, isMobile }) => {
  await open(page, '/rules/spending');
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(
    /Version 2 would have changed [\d,]+ outcomes\./,
  );
  await expect(page.getByText('outcomes changed, out of')).toBeVisible();
  await expect(page.getByRole('table', { name: /Payments by which version/ })).toBeVisible();

  if (isMobile) await page.getByRole('button', { name: /Show \d examples/ }).click();
  const examples = page.getByRole('region', { name: 'Examples' });
  await examples.getByRole('link').first().click();
  await expect(page).toHaveURL(/\/payments\/TXN-/);
  const shadow = page.getByText(/Spending v2 ran in shadow/);
  await expect(shadow).toBeVisible();
  await shadow.getByRole('link', { name: 'Compare v1 and v2' }).click();
  await expect(page).toHaveURL('/rules/spending?compare=2&beside=1');
  await expect(page.getByText('outcomes changed, out of')).toBeVisible();
});

test('the ID of a payment may look like the name of a file', async ({ page, request }) => {
  const id = 'TXN-ABCDEFGH.js';
  const answer = await request.get(`/v1/decisions/${id}`, {
    headers: { Authorization: `Bearer ${KEY}` },
    maxRedirects: 0,
  });
  expect(answer.status()).toBe(404);
  expect(answer.headers()['content-type']).toContain('json');
  await open(page, `/payments/${id}`);
  await expect(page.getByRole('heading', { name: 'There is no such payment.' })).toBeVisible();
});

test('a key that may only read sees rules and payments', async ({ page, request }) => {
  await withKey(request, 'READER', async ({ secret }) => {
    await open(page, '/cases', secret);
    await expect(page).toHaveURL('/rules');
    await expect(page.getByRole('link', { name: 'Cases' })).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Change the limits' })).toHaveCount(0);
    await page.getByRole('main').getByRole('link', { name: 'Spending' }).click();
    await expect(page.getByText('v1 is live')).toBeVisible();
    await expect(page.getByRole('button', { name: /Activate|Take the rule out/ })).toHaveCount(0);
    await expect(page.getByRole('link', { name: 'Make another version' })).toHaveCount(0);
    await expectSound(page);
  });
});

test('a key that is revoked leads back to the sign in', async ({ page, request }) => {
  await withKey(request, 'ANALYST', async ({ id, secret }) => {
    await open(page, '/cases', secret);
    await expect(page.getByRole('button', { name: 'Mark as fraud' })).toBeVisible();
    await call(request, 'DELETE', `/v1/keys/${id}`);
    await expect(page.getByText('The key does not work any more.')).toBeVisible({ timeout: 10_000 });
  });
});
