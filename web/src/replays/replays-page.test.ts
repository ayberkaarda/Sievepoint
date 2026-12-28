import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, UrlSegment, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { screen } from '@testing-library/dom';
import { userEvent } from '@testing-library/user-event';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { ReplayRow } from '../api/types';
import { Session } from '../app/session';
import { travel } from '../test/rule';
import { ReplaysPage } from './replays-page';

const ROW: ReplayRow = {
  id: 1,
  ruleId: null,
  version: null,
  from: null,
  until: null,
  state: 'QUEUED',
  createdBy: 'ben',
  createdAt: '2026-12-28T14:00:00Z',
  startedAt: null,
  finishedAt: null,
  attempt: 1,
  payments: 0,
  report: null,
  error: null,
};

describe('The page of the replays', () => {
  let rows: ReplayRow[];
  const startReplay = vi.fn((): Promise<ReplayRow> => Promise.resolve(ROW));
  const url = () => TestBed.inject(Router).url;
  const start = () => userEvent.click(screen.getByRole('button', { name: 'Start the replay' }));
  /** Loads the list again, as it happens every ten seconds. */
  const poll = async () => {
    document.dispatchEvent(new Event('visibilitychange'));
    await new Promise((resolve) => setTimeout(resolve, 20));
  };

  beforeEach(async () => {
    rows = [];
    startReplay.mockClear();
    TestBed.configureTestingModule({
      providers: [
        provideRouter(
          [
            {
              matcher: (segments) => ({
                consumed: segments,
                posParams: { id: segments[1] ?? new UrlSegment('', {}) },
              }),
              component: ReplaysPage,
            },
          ],
          withComponentInputBinding(),
        ),
        {
          provide: Api,
          useValue: {
            replays: () => Promise.resolve(rows),
            replay: () => Promise.resolve(ROW),
            rules: () => Promise.resolve([travel()]),
            startReplay,
          },
        },
        { provide: Session, useValue: { me: () => undefined } },
      ],
    });
    await RouterTestingHarness.create('/replays');
    await screen.findByLabelText('First day');
  });

  it('keeps the form when somebody else starts the first replay', async () => {
    await userEvent.click(screen.getByLabelText('What would another version have done?'));
    rows = [ROW];
    await poll();
    screen.getByRole('link', { name: /As it was decided/ });
    expect(screen.getByLabelText<HTMLInputElement>('What would another version have done?').checked).toBe(
      true,
    );
    expect(url()).toBe('/replays/new');
  });

  it('goes to the replay that was started, and starts it once', async () => {
    rows = [ROW];
    const button = screen.getByRole('button', { name: 'Start the replay' });
    button.click();
    button.click();
    await screen.findByRole('heading', { name: 'The replay waits for its turn.' });
    expect(url()).toBe('/replays/1');
    expect(startReplay).toHaveBeenCalledTimes(1);
  });

  it('loads the list again when nobody knows whether the replay started', async () => {
    startReplay.mockRejectedValueOnce(new Failure(504, 'unreachable', 'The server does not answer.'));
    rows = [ROW];
    await start();
    const said = (await screen.findByRole('alert')).textContent;
    expect(said).toContain('It is not known whether the replay started');
    expect(said).toContain('Look at the list of replays before you try again.');
    await screen.findByRole('link', { name: /As it was decided/ });
    expect(url()).toBe('/replays/new');

    startReplay.mockRejectedValueOnce(new Failure(409, 'too_many_replays', 'Enough of them are waiting.'));
    await start();
    expect((await screen.findByRole('alert')).textContent).toContain('The replay did not start');
  });
});
