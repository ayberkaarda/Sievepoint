import { render, screen } from '@testing-library/angular';
import { userEvent } from '@testing-library/user-event';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { RulesetView } from '../api/types';
import { openDialogs } from '../test/dialog';
import { LimitsDialog } from './limits-dialog';

const NOW: RulesetView = {
  revision: 7,
  review: 40,
  decline: 70,
  publishedAt: null,
  rules: [],
  shadows: [],
};
const limits = vi.fn((): Promise<RulesetView> => Promise.resolve({ ...NOW, revision: 8, review: 42 }));

async function change(after: RulesetView) {
  const [saved, outdated] = [vi.fn(), vi.fn()];
  await render(LimitsDialog, {
    inputs: { ruleset: NOW },
    on: { saved, outdated },
    providers: [{ provide: Api, useValue: { limits, ruleset: () => Promise.resolve(after) } }],
  });
  await userEvent.clear(screen.getByLabelText('REVIEW'));
  await userEvent.type(screen.getByLabelText('REVIEW'), '42');
  await userEvent.click(screen.getByRole('button', { name: 'Change the limits' }));
  return { saved, outdated };
}

describe('Other limits', () => {
  beforeAll(openDialogs);
  beforeEach(() => limits.mockClear());

  it('are sent with the revision that they were compared with', async () => {
    const { saved } = await change(NOW);
    expect(limits).toHaveBeenCalledWith(42, 70, 7);
    expect(saved).toHaveBeenCalledTimes(1);
  });

  it('are not called unchanged when only the answer was lost', async () => {
    limits.mockRejectedValueOnce(new Failure(0, 'unreachable', 'The server cannot be reached.'));
    const { saved, outdated } = await change({ ...NOW, revision: 8, review: 42 });
    expect((await screen.findByRole('alert')).textContent).toContain(
      'It is not known whether the limits were changed',
    );
    expect(outdated).toHaveBeenCalledTimes(1);
    expect(saved).not.toHaveBeenCalled();
    // They are live, as the dialog can see now, so there is nothing to send again.
    expect(screen.getByRole<HTMLButtonElement>('button', { name: 'Change the limits' }).disabled).toBe(true);
  });

  it('say what the service refused', async () => {
    limits.mockRejectedValueOnce(new Failure(400, 'invalid_rule', 'Not these.'));
    const { outdated } = await change(NOW);
    expect((await screen.findByRole('alert')).textContent).toContain('The limits were not changed');
    expect(outdated).not.toHaveBeenCalled();
  });
});
