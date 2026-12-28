import { render, screen } from '@testing-library/angular';
import { userEvent } from '@testing-library/user-event';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { AddedView, RuleView } from '../api/types';
import { travel, version } from '../test/rule';
import { VersionForm } from './version-form';

async function show(rule: RuleView) {
  const addVersion = vi.fn((): Promise<AddedView> => Promise.resolve({ version: 2, rule }));
  const unsure = vi.fn();
  const { rerender } = await render(VersionForm, {
    inputs: { rule },
    on: { unsure },
    providers: [{ provide: Api, useValue: { addVersion } }],
  });
  return Object.assign(addVersion, {
    unsure,
    /** The page has loaded the rule again. */
    poll: (now: RuleView) => rerender({ inputs: { rule: now }, on: { unsure } }),
  });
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

  it('keeps what somebody types when the page loads the rule again', async () => {
    const { poll } = await show(VELOCITY);
    await write('At least', '3');
    await poll(structuredClone(VELOCITY));
    expect(field('At least').value).toBe('3');
    // Somebody else has activated another version.
    await poll({
      ...VELOCITY,
      revision: VELOCITY.revision + 1,
      liveVersion: 2,
      versions: [
        version(2, { parameters: { measure: 'COUNT', atLeast: '9', windowSeconds: '60' }, points: 10 }),
        ...VELOCITY.versions,
      ],
    });
    expect([field('At least').value, field('Within').value, field('Points').value]).toEqual([
      '3',
      '10',
      '30',
    ]);
  });

  it('is saved once, also when somebody clicks again before the page goes on', async () => {
    const addVersion = await show(VELOCITY);
    await save();
    await save();
    expect(addVersion).toHaveBeenCalledTimes(1);
  });

  it('does not say that it was not saved when only the answer was lost', async () => {
    const addVersion = await show(VELOCITY);
    addVersion.mockRejectedValueOnce(new Failure(0, 'unreachable', 'The server cannot be reached.'));
    await save();
    const said = (await screen.findByRole('alert')).textContent;
    expect(said).toContain('It is not known whether the version was saved');
    expect(said).toContain('Look at the versions of this rule before you try again.');
    expect(addVersion.unsure).toHaveBeenCalledTimes(1);

    addVersion.mockRejectedValueOnce(new Failure(400, 'invalid_rule', 'Points are from 1 to 100.'));
    await save();
    expect((await screen.findByRole('alert')).textContent).toContain('The version was not saved');
    expect(addVersion.unsure).toHaveBeenCalledTimes(1);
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
