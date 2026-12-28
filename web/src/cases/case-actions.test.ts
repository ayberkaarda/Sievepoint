import { render, screen } from '@testing-library/angular';
import { userEvent } from '@testing-library/user-event';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { CaseView } from '../api/types';
import { CaseActions } from './case-actions';

const OPEN: CaseView = {
  transactionId: 'TXN-1',
  verdict: null,
  markedBy: null,
  markedAt: null,
  version: 2,
  alerts: [],
  events: [],
};
const MARKED: CaseView = {
  ...OPEN,
  verdict: 'FRAUD',
  markedBy: 'ana',
  markedAt: '2026-12-28T14:32:00Z',
  version: 3,
};

async function show(one: CaseView, api: Partial<Api>) {
  const changed = vi.fn();
  await render(CaseActions, {
    inputs: { case: one },
    on: { changed },
    providers: [{ provide: Api, useValue: api }],
  });
  return changed;
}

describe('The actions of a case', () => {
  it('send the version that was on the screen', async () => {
    const mark = vi.fn(() => Promise.resolve(MARKED));
    const changed = await show(OPEN, { mark });
    await userEvent.click(screen.getByRole('button', { name: 'Mark as fraud' }));
    expect(mark).toHaveBeenCalledWith('TXN-1', 'FRAUD', 2);
    expect(changed).toHaveBeenCalledWith({ now: MARKED, mine: true });
  });

  it('say who was faster, and show what the case is now', async () => {
    const now: CaseView = {
      ...MARKED,
      verdict: 'LEGITIMATE',
      events: [{ action: 'LEGITIMATE', createdBy: 'ben', createdAt: '2026-12-28T14:31:00Z' }],
    };
    const changed = await show(OPEN, {
      mark: () => Promise.reject(new Failure(409, 'outdated', 'The case has changed.')),
      case: () => Promise.resolve(now),
    });
    await userEvent.click(screen.getByRole('button', { name: 'Mark as fraud' }));
    await screen.findByText('ben marked this case as legitimate in the meantime.');
    expect(changed).toHaveBeenCalledWith({ now, mine: false });
  });

  it('keep the buttons when nothing was saved', async () => {
    const changed = await show(OPEN, {
      mark: () => Promise.reject(new Failure(0, 'unreachable', 'The server cannot be reached.')),
    });
    await userEvent.click(screen.getByRole('button', { name: 'Mark as legitimate' }));
    expect((await screen.findByRole('alert')).textContent).toContain('Your mark was not saved');
    expect(screen.getByRole<HTMLButtonElement>('button', { name: 'Mark as legitimate' }).disabled).toBe(
      false,
    );
    expect(changed).not.toHaveBeenCalled();
  });

  it('offer the next case and the way back after a mark', async () => {
    const undo = vi.fn(() => Promise.resolve(OPEN));
    await show(MARKED, { undo });
    expect(screen.getByRole('status').textContent).toContain('Marked as fraud');
    screen.getByRole('button', { name: 'Open next case' });
    await userEvent.click(screen.getByRole('button', { name: 'Undo mark' }));
    expect(undo).toHaveBeenCalledWith('TXN-1', 3);
  });
});
