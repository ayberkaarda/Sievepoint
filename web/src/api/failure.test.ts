import { HttpErrorResponse } from '@angular/common/http';
import { Failure } from './failure';

const answer = (status: number, error: unknown = null) =>
  Failure.of(new HttpErrorResponse({ status, error }));

describe('A request that did not work', () => {
  it('may have changed something if no answer arrived', () => {
    expect(answer(0).unanswered).toBe(true);
    expect(answer(502, '<html>').unanswered).toBe(true);
    expect(answer(504).unanswered).toBe(true);
    // The answer began and was not complete.
    expect(answer(201, { error: new SyntaxError(), text: '{"vers' }).unanswered).toBe(true);
    expect(Failure.of(new Error('timeout')).unanswered).toBe(true);
  });

  it('has a reason if the service answered', () => {
    const refused = answer(400, { code: 'invalid_rule', detail: 'Points are from 1 to 100.' });
    expect(refused.unanswered).toBe(false);
    expect(refused.message).toBe('Points are from 1 to 100.');
    expect(answer(409, { code: 'rules_changed', detail: '' }).unanswered).toBe(false);
    expect(answer(500).unanswered).toBe(false);
  });
});
