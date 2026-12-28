import { render, screen } from '@testing-library/angular';
import { userEvent } from '@testing-library/user-event';
import { Api } from '../api/api';
import type { RuleView } from '../api/types';
import { travel, version } from '../test/rule';
import { VersionForm } from './version-form';

async function show(rule: RuleView) {
  const addVersion = vi.fn(() => Promise.resolve({ version: 2, rule }));
  await render(VersionForm, {
    inputs: { rule },
    providers: [{ provide: Api, useValue: { addVersion } }],
  });
  return addVersion;
}
const field = (name: string) => screen.getByLabelText<HTMLInputElement>(name);
async function write(name: string, text: string): Promise<void> {
  await userEvent.clear(field(name));
  await userEvent.type(field(name), text);
}
const save = () => userEvent.click(screen.getByRole('button', { name: 'Save as a draft' }));

const VELOCITY: RuleView = travel({
  id: 'velocity',
  kind: 'VELOCITY',
  liveVersion: 1,
  versions: [
    version(1, { parameters: { measure: 'COUNT', atLeast: '5', windowSeconds: '600' }, points: 30 }),
  ],
});

describe('A new version', () => {
  it('begins with the numbers of the live one and is sent as the API wants it', async () => {
    const addVersion = await show(VELOCITY);
    expect(field('Within').value).toBe('10');
    await write('At least', '3');
    await write('Why', 'Three instead of five');
    await save();
    expect(addVersion).toHaveBeenCalledWith(
      'velocity',
      30,
      { measure: 'COUNT', atLeast: '3', windowSeconds: '600' },
      'Three instead of five',
    );
  });

  it('counts money in euros', async () => {
    const addVersion = await show(VELOCITY);
    await userEvent.click(screen.getByLabelText('Their sum'));
    await write('At least', '1,500.50');
    await save();
    expect(addVersion).toHaveBeenCalledWith(
      'velocity',
      30,
      { measure: 'SUM_CENTS', atLeast: '150050', windowSeconds: '600' },
      '',
    );
  });

  it('is not sent with a number that cannot be right, and says which one', async () => {
    const addVersion = await show(VELOCITY);
    await write('Points', '101');
    await save();
    expect(addVersion).not.toHaveBeenCalled();
    expect(field('Points').getAttribute('aria-invalid')).toBe('true');
    expect(document.activeElement).toBe(field('Points'));
  });
});
