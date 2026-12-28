import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { screen, within } from '@testing-library/dom';
import { userEvent } from '@testing-library/user-event';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { AddedView, ComparisonView, RulesetView, RuleView } from '../api/types';
import { Session } from '../app/session';
import { openDialogs } from '../test/dialog';
import { travel, version } from '../test/rule';
import { RulePage } from './rule-page';

const none = { payments: 0, fraud: 0 };
const RAN = [{ from: '2026-12-01T09:00:00Z', until: null }];
/** Version 5 runs in shadow next to version 4, and ran next to version 2 before. */
const RULE: RuleView = travel({
  versions: travel().versions.map((one) => (one.version === 5 ? { ...one, shadowPeriods: RAN } : one)),
});

function comparison(candidate: number, live: number): ComparisonView {
  return {
    ruleId: RULE.id,
    candidate,
    live: live === 0 ? null : live,
    payments: 100 * live,
    both: none,
    onlyLive: none,
    onlyCandidate: { payments: 3, fraud: 1 },
    neither: { payments: 100 * live - 3, fraud: 0 },
    transitions: [{ from: 'APPROVE', to: 'REVIEW', onlyLive: 0, onlyCandidate: 3, both: 0 }],
    examples: [],
  };
}

describe('The page of a rule', () => {
  let rule: RuleView;
  let ruleset: Partial<RulesetView>;
  const api = {
    rule: vi.fn((id: string) => Promise.resolve({ ...rule, id })),
    ruleset: vi.fn(() => Promise.resolve(ruleset)),
    comparison: vi.fn((_: string, candidate: number, live: number | undefined) =>
      Promise.resolve(comparison(candidate, live ?? rule.liveVersion ?? 0)),
    ),
    activate: vi.fn((): Promise<RuleView> => Promise.resolve(rule)),
    retire: vi.fn((): Promise<RuleView> => Promise.resolve(rule)),
    rollBack: vi.fn((): Promise<RuleView> => Promise.resolve(rule)),
    addVersion: vi.fn((): Promise<AddedView> => Promise.resolve({ version: 6, rule })),
  };
  const press = (name: string | RegExp) => userEvent.click(screen.getByRole('button', { name }));
  const dialog = () => screen.getByRole('alertdialog', { hidden: true });
  const answer = (name: string) =>
    userEvent.click(within(dialog()).getByRole('button', { name, hidden: true }));
  const note = () => document.querySelector('.panel .note')?.textContent ?? '';
  const settle = () => new Promise((resolve) => setTimeout(resolve, 20));
  /** Loads everything again, as it happens every few seconds. */
  const poll = async () => {
    document.dispatchEvent(new Event('visibilitychange'));
    await settle();
  };

  beforeAll(openDialogs);
  beforeEach(() => {
    vi.clearAllMocks();
    rule = RULE;
    ruleset = { revision: 7, publishedAt: '2026-12-01T09:00:00Z' };
    TestBed.configureTestingModule({
      providers: [
        provideRouter(
          [
            {
              // One route for the page with the form and without it, as in the console.
              matcher: ([rules, id, add]) =>
                rules && id
                  ? {
                      consumed: add ? [rules, id, add] : [rules, id],
                      posParams: { id, ...(add ? { add } : {}) },
                    }
                  : null,
              component: RulePage,
            },
          ],
          withComponentInputBinding(),
        ),
        { provide: Api, useValue: api },
        { provide: Session, useValue: { me: () => undefined, admin: () => true } },
      ],
    });
  });

  async function open(path = '/rules/impossible-travel') {
    const harness = await RouterTestingHarness.create(path);
    await settle();
    return harness;
  }

  it('sends the revision at which the versions were read, and not that of another request', async () => {
    // Somebody else activates version 5 between the two requests.
    ruleset = { ...ruleset, revision: 8 };
    await open();
    await press('Take the rule out');
    await answer('Take it out');
    expect(api.retire).toHaveBeenCalledWith('impossible-travel', 7);
  });

  it('does not change what an open question is about', async () => {
    await open();
    await press('Roll back to v2');
    const asked = dialog().textContent;
    rule = travel({ revision: 8, liveVersion: 5, shadowVersion: null, rollBackTo: 4 });
    await poll();
    expect(note()).toContain('v5 is live');
    expect(dialog().textContent).toBe(asked);
    await answer('Roll back to v2');
    expect(api.rollBack).toHaveBeenCalledWith('impossible-travel', 7);
  });

  it('sends a change once', async () => {
    await open();
    await press('Take the rule out');
    const yes = within(dialog()).getByRole('button', { name: 'Take it out', hidden: true });
    yes.click();
    yes.click();
    await settle();
    expect(api.retire).toHaveBeenCalledTimes(1);
  });

  it('forgets a question when somebody goes to another rule', async () => {
    const harness = await open();
    await press('Take the rule out');
    await harness.navigateByUrl('/rules/spending');
    await settle();
    expect(screen.queryByRole('alertdialog', { hidden: true })).toBeNull();
  });

  it('does not call a change failed when only the answer was lost', async () => {
    await open();
    api.activate.mockRejectedValueOnce(new Failure(0, 'unreachable', 'The server cannot be reached.'));
    await press('Activate v5');
    rule = travel({ revision: 8, liveVersion: 5, shadowVersion: null, rollBackTo: 4 });
    await answer('Activate v5');
    await settle();
    expect(note()).toContain('It is not known whether v5 was activated');
    expect(note()).toContain('v5 is live. Look at the versions before you try again.');
  });

  it('says what became of a change without asking for anything else', async () => {
    await open();
    ruleset = {};
    api.ruleset.mockRejectedValue(new Failure(0, 'unreachable', 'The server cannot be reached.'));
    rule = travel({ revision: 8, liveVersion: 5, shadowVersion: null, rollBackTo: 4 });
    await press('Activate v5');
    await answer('Activate v5');
    await settle();
    expect(note()).toContain('v5 is live');
    expect(note()).toContain('as soon as the change has reached the engines');
    api.ruleset.mockImplementation(() => Promise.resolve(ruleset));
  });

  it('names the version that was saved, and not a newer one of somebody else', async () => {
    await open('/rules/impossible-travel/new');
    const after = travel({ versions: [version(7), version(6), ...RULE.versions] });
    api.addVersion.mockResolvedValueOnce({ version: 6, rule: after });
    await press('Save as a draft');
    await settle();
    expect(TestBed.inject(Router).url).toBe('/rules/impossible-travel');
    expect(note()).toContain('v6 is a draft');
  });

  it('compares with the version of the address, also if another one is live now', async () => {
    await open('/rules/impossible-travel?compare=5&beside=2');
    expect(api.comparison).toHaveBeenCalledWith('impossible-travel', 5, 2);
    expect(document.body.textContent).toContain('The shadow run of v5 next to v2 is over.');
    expect(screen.getByRole('heading', { level: 1 }).textContent).toContain('Version 4 decides');
  });

  it('asks about the live version, whichever pair the page compares', async () => {
    await open('/rules/impossible-travel?compare=5&beside=2');
    await press('Activate v5');
    await settle();
    expect(api.comparison).toHaveBeenLastCalledWith('impossible-travel', 5, 4);
    expect(dialog().textContent).toContain('In the shadow run, 3 of 400 payments');
  });

  it('knows that a rule with only a version in shadow is asked', async () => {
    rule = travel({ ...RULE, liveVersion: null, rollBackTo: null });
    await open();
    expect(note()).toContain('No version is live');
    expect(document.body.textContent).toContain('Impossible travel v5 runs in shadow on');
    expect(note()).toContain('v5 runs in shadow. It is asked about every payment and decides nothing.');
  });
});
