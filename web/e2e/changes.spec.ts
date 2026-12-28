import { expect, type Page, test } from '@playwright/test';
import type { CasesView, CaseView, RuleView, RulesetView } from '../src/api/types';
import { call, expectSound, open } from './console';

const button = (page: Page, name: string | RegExp) => page.getByRole('button', { name });
/** What a rule page says about the last change, at the top of its versions. */
const news = (page: Page) => page.getByRole('region', { name: /^Versions of/ }).locator('.note');

test('a case is marked, taken back, and the next one is opened', async ({ page }) => {
  await open(page, '/cases');
  const title = page.getByRole('region', { name: 'List of cases' }).getByRole('heading');
  const open0 = Number((await title.textContent())?.replace(/\D/g, ''));
  const url = page.url();

  await button(page, 'Mark as fraud').click();
  await expect(page.getByText('Marked as fraud')).toBeVisible();
  await expect(button(page, 'Open next case')).toBeFocused();
  await expect(title).toHaveText(new RegExp(`^${(open0 - 1).toLocaleString('en')} open`));
  await expectSound(page);

  await button(page, 'Undo mark').click();
  await expect(button(page, 'Mark as fraud')).toBeFocused();
  await expect(title).toHaveText(new RegExp(`^${open0.toLocaleString('en')} open`));

  await button(page, 'Mark as legitimate').click();
  await button(page, 'Open next case').click();
  await expect(page).not.toHaveURL(url);
  await expect(button(page, 'Mark as fraud')).toBeVisible();
  await page.goBack();
  await expect(page).toHaveURL(url);
  await button(page, 'Undo mark').click();
  await expect(button(page, 'Mark as fraud')).toBeVisible();
});

test('nothing is overwritten when somebody else was faster', async ({ page, request }) => {
  const { items } = await call<CasesView>(request, 'GET', '/v1/cases?state=OPEN');
  const { transactionId = '', version = 0 } = items[3] ?? {};
  // Just before the mark of the page arrives, another one does.
  await page.route('**/mark', async (route) => {
    await call<CaseView>(request, 'POST', `/v1/cases/${transactionId}/mark`, {
      verdict: 'LEGITIMATE',
      version,
    });
    await route.continue();
  });
  await open(page, `/cases/${transactionId}`);
  await button(page, 'Mark as fraud').click();
  await expect(page.getByText('Your mark was not saved')).toBeVisible();
  await expect(page.getByText('marked this case as legitimate in the meantime.')).toBeVisible();
  await expect(page.getByText('Marked as legitimate')).toBeVisible();
  await expectSound(page);
  await button(page, 'Undo mark').click();
  await expect(button(page, 'Mark as fraud')).toBeVisible();
});

test('a version is made, compared in shadow, activated and rolled back', async ({ page, request }) => {
  const before = await call<RuleView>(request, 'GET', '/v1/rules/amount');
  const live = `v${before.liveVersion}`;
  const next = `v${Math.max(...before.versions.map((one) => one.version)) + 1}`;

  await open(page, '/rules/amount');
  await page.getByRole('link', { name: 'Make another version' }).click();
  await page.getByLabel('Over').fill('-1');
  await button(page, 'Save as a draft').click();
  await expect(page.getByLabel('Over')).toBeFocused();
  await expectSound(page);
  await page.getByLabel('Over').fill('900');
  await page.getByLabel('Why').fill('From the browser test');
  await button(page, 'Save as a draft').click();
  await expect(news(page)).toContainText(`${next} is a draft`);

  await button(page, `Put ${next} in shadow`).click();
  const dialog = page.getByRole('alertdialog');
  await expect(dialog).toContainText(
    `${next} is asked about every payment as soon as the change has reached the engines, and decides nothing.`,
  );
  await expectSound(page);
  // The answer that changes nothing has the focus, and Escape does the same.
  await expect(dialog.getByRole('button', { name: 'Cancel' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(dialog).toHaveCount(0);
  await expect(button(page, `Put ${next} in shadow`)).toBeFocused();
  await page.keyboard.press('Enter');
  await dialog.getByRole('button', { name: `Put ${next} in shadow` }).click();
  await expect(news(page)).toContainText(`${next} runs in shadow`);
  await expect(news(page)).toBeFocused();

  await button(page, `Activate ${next}`).click();
  await expect(dialog).toContainText(/In the shadow run|The shadow run has not seen a payment yet/);
  await expect(dialog.getByRole('row').nth(1)).toContainText('€900.00');
  await expect(dialog.getByRole('button', { name: `Keep ${live}` })).toBeFocused();
  await dialog.getByRole('button', { name: `Activate ${next}` }).click();
  await expect(news(page)).toContainText(`${next} is live since`);

  await button(page, `Roll back to ${live}`).click();
  await expect(dialog).toContainText(
    `${live} decides every payment as soon as the change has reached the engines, in place of ${next}.`,
  );
  await expectSound(page);
  await dialog.getByRole('button', { name: `Roll back to ${live}` }).click();
  await expect(news(page)).toContainText(`${live} is live since`);
  expect((await call<RuleView>(request, 'GET', '/v1/rules/amount')).liveVersion).toBe(before.liveVersion);
  await expectSound(page);
});

test('a change of somebody else in between is shown and not overwritten', async ({ page, request }) => {
  await open(page, '/rules/spending');
  await button(page, 'Activate v2').click();
  const { revision, review, decline } = await call<RulesetView>(request, 'GET', '/v1/ruleset');
  await call(request, 'PUT', '/v1/ruleset/limits', { revision, review: review + 1, decline });
  try {
    await page.getByRole('alertdialog').getByRole('button', { name: 'Activate v2' }).click();
    await expect(news(page)).toContainText('v2 was not activated');
    await expect(news(page)).toContainText('v1 is live.');
    await expectSound(page);
  } finally {
    await call(request, 'PUT', '/v1/ruleset/limits', { revision: revision + 1, review, decline });
  }
});

test('the limits are changed next to the old ones', async ({ page, request }) => {
  await open(page, '/rules');
  await button(page, 'Change the limits').click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByLabel('REVIEW')).toBeFocused();
  await dialog.getByLabel('REVIEW').fill('80');
  await expect(dialog.getByRole('button', { name: 'Change the limits' })).toBeDisabled();
  await expectSound(page);
  await dialog.getByLabel('REVIEW').fill('42');
  await expect(dialog).toContainText('APPROVE 0 to 41');
  await page.keyboard.press('Enter');
  await expect(dialog).toHaveCount(0);
  await expect(page.getByText('The limits are changed')).toBeVisible();
  await expect(page.getByText('0 to 41')).toBeVisible();
  const { revision } = await call<RulesetView>(request, 'GET', '/v1/ruleset');
  await call(request, 'PUT', '/v1/ruleset/limits', { revision, review: 40, decline: 70 });
});

test('a replay proves the past and tries a version', async ({ page }) => {
  test.setTimeout(300_000);
  await open(page, '/replays/new');
  await button(page, 'Start the replay').click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(
    /All [\d,]+ decisions came out the same\./,
    { timeout: 120_000 },
  );
  await expect(page.getByText('The replay gave the same digest')).toBeVisible();
  await expectSound(page);

  await page.getByRole('link', { name: 'Start a replay' }).click();
  await page.getByText('What would another version have done?').click();
  await page.getByLabel('Version', { exact: true }).selectOption({ value: 'spending/2' });
  await button(page, 'Start the replay').click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(
    /Spending v2 would have changed [\d,]+ outcomes\./,
    { timeout: 120_000 },
  );
  await expect(page.getByRole('heading', { name: 'Who was right when they disagreed?' })).toBeVisible();
  await expectSound(page);
});
