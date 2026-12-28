import { Component, computed, inject, input, output, signal } from '@angular/core';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { ReplayRequest, ReplayRow, RuleView } from '../api/types';
import { Button } from '../ui/button';
import { Note } from '../ui/note';
import { summary } from '../words/rules';
import { ruleName } from '../words/text';

const DAY = 24 * 60 * 60 * 1000;

/** What to decide again: everything as it was, or with another version, and for which days. */
@Component({
  selector: 'sp-replay-form',
  imports: [Button, Note],
  template: `
    <form class="form" novalidate (submit)="start($event)">
      <fieldset class="choice stacked">
        <legend>What to ask</legend>
        <label>
          <input type="radio" name="what" [checked]="!withVersion()" (change)="withVersion.set(false)" />
          <span>Do the same payments get the same decisions?</span>
        </label>
        <label>
          <input type="radio" name="what" [checked]="withVersion()" (change)="withVersion.set(true)" />
          <span>What would another version have done?</span>
        </label>
      </fieldset>
      @if (withVersion()) {
        <div class="field wide">
          <label for="version">Version</label>
          <select id="version" (change)="version.set(value($event))">
            @for (rule of choices(); track rule.id) {
              <optgroup [label]="rule.name">
                @for (one of rule.versions; track one.value) {
                  <option [value]="one.value" [selected]="one.value === chosen()">{{ one.name }}</option>
                }
              </optgroup>
            }
          </select>
          <p class="hint">It is asked about every payment in place of the version that was live</p>
        </div>
      }
      <div class="pair">
        <div class="field" [class.wrong]="problem()">
          <label for="from">First day</label>
          <input
            id="from"
            type="date"
            [value]="from()"
            (input)="from.set(value($event))"
            aria-describedby="days"
            [attr.aria-invalid]="problem() ? 'true' : null"
          />
        </div>
        <div class="field" [class.wrong]="problem()">
          <label for="until">Last day</label>
          <input
            id="until"
            type="date"
            [value]="until()"
            (input)="until.set(value($event))"
            aria-describedby="days"
            [attr.aria-invalid]="problem() ? 'true' : null"
          />
        </div>
        <p class="hint" id="days" [class.wrong]="problem()">
          {{ problem() ?? 'In UTC. Leave both empty for everything that is still there' }}
        </p>
      </div>
      @if (trouble(); as trouble) {
        <sp-note kind="bad" head="The replay did not start">{{ trouble.message }}</sp-note>
      }
      <div class="buttons">
        <button spButton type="submit" [disabled]="busy()">Start the replay</button>
        @if (cancellable()) {
          <button class="link" type="button" (click)="cancelled.emit()">Cancel</button>
        }
      </div>
    </form>
  `,
})
export class ReplayForm {
  private readonly api = inject(Api);
  readonly rules = input.required<RuleView[]>();
  readonly cancellable = input(true);
  readonly started = output<ReplayRow>();
  readonly cancelled = output();

  protected readonly withVersion = signal(false);
  protected readonly version = signal('');
  protected readonly from = signal('');
  protected readonly until = signal('');
  protected readonly busy = signal(false);
  protected readonly trouble = signal<Failure | undefined>(undefined);

  /** Rules about shared devices are never part of a decision, so there is nothing to replay. */
  protected readonly choices = computed(() =>
    this.rules()
      .filter((rule) => rule.kind !== 'SHARED_DEVICE')
      .map((rule) => ({
        id: rule.id,
        name: ruleName(rule.id),
        versions: rule.versions.map((one) => ({
          value: `${rule.id}/${String(one.version)}`,
          name: `${ruleName(rule.id)} v${String(one.version)}${one.status === 'LIVE' ? ', live' : ''}: ${summary(rule.kind, one.parameters)}`,
        })),
      })),
  );
  /** At first the version that somebody most likely wonders about. */
  protected readonly chosen = computed(() => {
    if (this.version() !== '') return this.version();
    const rules = this.rules().filter((rule) => rule.kind !== 'SHARED_DEVICE');
    const rule = rules.find((one) => one.shadowVersion !== null) ?? rules[0];
    return rule ? `${rule.id}/${String(rule.shadowVersion ?? rule.versions[0]?.version ?? 1)}` : '';
  });
  protected readonly problem = computed(() =>
    this.from() !== '' && this.until() !== '' && this.from() > this.until()
      ? 'The first day is after the last one.'
      : undefined,
  );

  protected value(event: Event): string {
    return (event.target as HTMLInputElement | HTMLSelectElement).value;
  }

  protected async start(event: Event): Promise<void> {
    event.preventDefault();
    if (this.busy() || this.problem() !== undefined) return;
    const request: ReplayRequest = {};
    if (this.withVersion()) {
      const [ruleId = '', version = ''] = this.chosen().split('/');
      Object.assign(request, { ruleId, version: Number(version) });
    }
    if (this.from() !== '') request.from = `${this.from()}T00:00:00Z`;
    // The API wants the first moment that does not count any more.
    if (this.until() !== '')
      request.until = new Date(Date.parse(`${this.until()}T00:00:00Z`) + DAY).toISOString();
    this.busy.set(true);
    this.trouble.set(undefined);
    try {
      this.started.emit(await this.api.startReplay(request));
    } catch (error) {
      this.trouble.set(Failure.of(error));
    } finally {
      this.busy.set(false);
    }
  }
}
