import { Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { DecisionView } from '../api/types';
import { lateness, outcomeWord } from '../words/sentences';
import { ruleName } from '../words/text';
import { day, exactClock, sameDay } from '../words/time';

/** What did not change the score: the two times of a payment, and the versions in shadow. */
@Component({
  selector: 'sp-circumstances',
  imports: [RouterLink],
  template: `
    <p>{{ times() }}</p>
    @for (shadow of shadows(); track shadow.rule) {
      <p>
        {{ shadow.text }}
        <a
          [routerLink]="['/rules', shadow.rule]"
          [queryParams]="{ compare: shadow.version, beside: shadow.beside }"
          >{{ shadow.link }}</a
        >
      </p>
    }
  `,
  host: { class: 'circumstances' },
})
export class Circumstances {
  readonly decision = input.required<DecisionView>();

  protected readonly times = computed(() => {
    const { occurredAt, decidedAt } = this.decision();
    const decided = sameDay(occurredAt, decidedAt)
      ? exactClock(decidedAt)
      : `${day(decidedAt)} ${exactClock(decidedAt)}`;
    return `Event time ${day(occurredAt)} ${exactClock(occurredAt)}, decided at ${decided}. ${lateness(this.decision())}`;
  });

  protected readonly shadows = computed(() => {
    const decision = this.decision();
    return decision.shadows.map(({ result, score, outcome }) => {
      const live = decision.results.find((other) => other.ruleId === result.ruleId);
      const name = `${ruleName(result.ruleId)} v${String(result.version)}`;
      const matched = result.status === 'MATCHED';
      const answer = !matched
        ? 'did not match this payment'
        : live?.status === 'MATCHED'
          ? 'also matched this payment'
          : 'matched this payment';
      const difference =
        outcome === decision.outcome
          ? score === decision.score
            ? ''
            : ` With it the score would have been ${String(score)}.`
          : ` With it the score would have been ${String(score)} and the outcome ${outcomeWord(outcome)}.`;
      return {
        rule: result.ruleId,
        version: result.version,
        // The rule may have another live version by now.
        beside: live?.version ?? 0,
        text: `${name} ran in shadow. It ${answer}${matched ? ' and added nothing' : ''}.${difference}`,
        link: live
          ? `Compare v${String(live.version)} and v${String(result.version)}`
          : `Look at v${String(result.version)}`,
      };
    });
  });
}
