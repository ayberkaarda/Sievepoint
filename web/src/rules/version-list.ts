import { Component, computed, input, output } from '@angular/core';
import type { RuleView, VersionView } from '../api/types';
import { Button } from '../ui/button';
import { many } from '../words/number';
import { summary } from '../words/rules';
import { capital } from '../words/text';
import { moment, periods } from '../words/time';

export type Change = 'activate' | 'roll-back' | 'shadow' | 'end-shadow' | 'retire';

const STATUS: Record<VersionView['status'], string> = {
  DRAFT: 'Draft',
  SHADOW: 'Shadow',
  LIVE: 'Live',
  ROLLED_BACK: 'Rolled back',
  RETIRED: 'Retired',
};

/** Every version of a rule with what became of it, and what can be done with it. */
@Component({
  selector: 'sp-version-list',
  imports: [Button],
  template: `
    <ol class="versions">
      @for (one of versions(); track one.version) {
        <li [class.live]="one.live">
          <div class="first">
            <span>v{{ one.version }}</span> <span>{{ one.status }}</span>
          </div>
          <p class="what">{{ one.what }}</p>
          <p class="when">{{ one.when }}</p>
          <p class="when">{{ one.made }}</p>
          @if (changing()) {
            <div class="do">
              @for (action of one.actions; track action.change) {
                @if (action.look === 'link') {
                  <button
                    class="link"
                    type="button"
                    (click)="chosen.emit({ change: action.change, version: one.version })"
                  >
                    {{ action.name }}
                  </button>
                } @else {
                  <button
                    [spButton]="action.look"
                    [back]="action.change === 'roll-back'"
                    type="button"
                    (click)="chosen.emit({ change: action.change, version: one.version })"
                  >
                    {{ action.name }}
                  </button>
                }
              }
            </div>
          }
        </li>
      }
    </ol>
  `,
})
export class VersionList {
  readonly rule = input.required<RuleView>();
  /** Whether this key may change rules. */
  readonly changing = input(false);
  readonly chosen = output<{ change: Change; version: number }>();

  protected readonly versions = computed(() => {
    const rule = this.rule();
    return rule.versions.map((one) => ({
      version: one.version,
      live: one.status === 'LIVE',
      status: STATUS[one.status],
      what: `${summary(rule.kind, one.parameters)}. ${many(one.points, 'point')}`,
      when: when(one),
      made: `${one.note === '' ? '' : `${one.note}. `}Made by ${one.createdBy}, ${moment(one.createdAt)}`,
      actions: actions(rule, one),
    }));
  });
}

function when(one: VersionView): string {
  const live = periods(one.periods);
  const shadow = periods(one.shadowPeriods);
  return one.periods.length + one.shadowPeriods.length === 0
    ? 'Never live'
    : [
        shadow === '' ? '' : `In shadow ${shadow}`,
        live === '' ? '' : shadow === '' ? capital(live) : `live ${live}`,
      ]
        .filter((text) => text !== '')
        .join(', ');
}

interface Action {
  change: Change;
  name: string;
  look: 'primary' | 'secondary' | 'link';
}

/** One button for what is most likely, and links for the rest. */
function actions(rule: RuleView, one: VersionView): Action[] {
  const name = `v${String(one.version)}`;
  // What is found after the decision is not part of a score, so there is nothing to compare (ADR-0012).
  const comparable = rule.kind !== 'SHARED_DEVICE';
  switch (one.status) {
    case 'LIVE':
      return [{ change: 'retire', name: 'Take the rule out', look: 'link' }];
    case 'SHADOW':
      return [
        { change: 'activate', name: `Activate ${name}`, look: 'primary' },
        { change: 'end-shadow', name: 'End the shadow run', look: 'link' },
      ];
    case 'DRAFT':
      return comparable
        ? [
            { change: 'shadow', name: `Put ${name} in shadow`, look: 'secondary' },
            { change: 'activate', name: `Activate ${name}`, look: 'link' },
          ]
        : [{ change: 'activate', name: `Activate ${name}`, look: 'secondary' }];
    default:
      return [
        rule.rollBackTo === one.version
          ? { change: 'roll-back', name: `Roll back to ${name}`, look: 'secondary' }
          : { change: 'activate', name: `Activate ${name}`, look: 'link' },
        ...(comparable ? [{ change: 'shadow', name: 'Put in shadow', look: 'link' } as const] : []),
      ];
  }
}
