import { provideRouter } from '@angular/router';
import { render, screen } from '@testing-library/angular';
import type { ComparisonView, ReplayReport } from '../api/types';
import { ofReplay, ofShadow, type Compared } from '../words/comparison';
import { Comparison } from './comparison';

const none = { payments: 0, fraud: 0 };
const VIEW: ComparisonView = {
  ruleId: 'impossible-travel',
  candidate: 5,
  live: 4,
  payments: 100,
  both: { payments: 1, fraud: 0 },
  onlyLive: none,
  onlyCandidate: { payments: 3, fraud: 2 },
  neither: { payments: 96, fraud: 1 },
  transitions: [{ from: 'APPROVE', to: 'REVIEW', onlyLive: 0, onlyCandidate: 1, both: 0 }],
  examples: [],
};

async function show(compared: Compared | undefined): Promise<string> {
  if (!compared) throw new Error('nothing is compared');
  await render(Comparison, { inputs: { compared }, providers: [provideRouter([])] });
  return document.body.textContent.replace(/\s+/g, ' ');
}

describe('What another version would have changed', () => {
  it('names the disagreements of a shadow run', async () => {
    const said = await show(ofShadow(VIEW, 35, 35));
    expect(said).toContain('outcome changed, out of 3 disagreements.');
    expect(said).toContain('In the other 2 the outcome stayed the same.');
  });

  it('keeps apart what changed because of the points', async () => {
    const [change] = VIEW.transitions;
    if (!change) throw new Error('no change');
    const said = await show(
      ofShadow({ ...VIEW, transitions: [{ ...change, onlyCandidate: 0, both: 1 }] }, 35, 60),
    );
    expect(said).toContain('outcome changed.');
    expect(said).toContain('In 3 disagreements the outcome stayed the same.');
  });

  it('does not connect what a replay has counted apart', async () => {
    // One payment matched both and got other points. Another one matched only the candidate and kept its outcome.
    const report: ReplayReport = {
      payments: 100,
      identical: 100,
      different: [],
      digest: 'a',
      replayDigest: 'a',
      complete: true,
      comparison: {
        both: { payments: 1, fraud: 0 },
        onlyLive: none,
        onlyCandidate: { payments: 1, fraud: 1 },
        neither: { payments: 98, fraud: 0 },
        outcomes: { 'REVIEW>DECLINE': 1 },
      },
    };
    const said = await show(ofReplay(2, report));
    expect(said).toContain('outcome changed.');
    expect(said).not.toContain('disagreement');
    expect(said).not.toContain('stayed the same');
  });

  it('does not speak of a disagreement when no version was live', async () => {
    const said = await show(ofShadow({ ...VIEW, live: null, both: none }, undefined, 35));
    expect(said).toContain(
      'No version was live next to v5. It matched 3 payments, and 2 of them were labelled fraud.',
    );
    expect(said).toContain('outcome changed, out of 3 matches.');
    expect(said).not.toContain('disagree');
    expect(screen.queryByRole('table')).toBeNull();
  });
});
