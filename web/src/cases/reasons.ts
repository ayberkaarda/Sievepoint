import { Component, computed, input } from '@angular/core';
import type { AlertView, DecisionView, RuleView } from '../api/types';
import { small, ruleName } from '../words/text';
import { summary } from '../words/rules';
import { bandOf, bands, gap, type Limits } from '../words/score';
import { alertSentence, askedLater, otherCustomers, sentence, withoutMatch } from '../words/sentences';
import { Parts } from '../ui/parts';

/** Why a payment got its score: one sentence for each rule that matched, and where the sum stands. */
@Component({
  selector: 'sp-reasons',
  imports: [Parts],
  template: `
    <ol class="reasons">
      @for (hit of hits(); track hit.id) {
        <li>
          <span class="points">{{ hit.points }}</span>
          <div>
            <p class="say"><sp-parts [parts]="hit.parts" /></p>
            <p class="source">
              {{ hit.name }}<span class="wide"> adds {{ hit.points }}.{{ hit.limit }}</span>
            </p>
          </div>
        </li>
      }
      <li class="total">
        <span class="points">{{ decision().score }}</span>
        <p class="say">
          {{ verdict().text }}<span class="wide">{{ verdict().limit }}</span
          >.
        </p>
        <div class="rest">
          <div class="scale" aria-hidden="true">
            <div class="bands" [style.grid-template-columns]="columns()">
              @for (band of scale(); track band.name) {
                <div class="band" [class.on]="band.name === decision().outcome">
                  <div class="bar"></div>
                  <strong>{{ band.name }}</strong>&ngsp;<span>{{ band.range }}</span>
                </div>
              }
              <span class="point" [style.left]="at()"></span>
            </div>
          </div>
          <p class="source">{{ rest() }}</p>
        </div>
      </li>
      @for (alert of found(); track alert.id) {
        <li class="alert">
          <strong class="after">After the decision</strong>
          <div>
            <p class="say"><sp-parts [parts]="alert.parts" /></p>
            @if (alert.others) {
              <p class="source">Some of the others: {{ alert.others }}.</p>
            }
            <p class="source">{{ alert.name }} is asked later and adds nothing.{{ alert.limit }}</p>
          </div>
        </li>
      }
    </ol>
  `,
})
export class Reasons {
  readonly decision = input.required<DecisionView>();
  /** The limits of the revision that decided. */
  readonly limits = input.required<Limits>();
  readonly rules = input.required<RuleView[]>();
  readonly alerts = input<AlertView[]>([]);

  private readonly kindOf = (id: string) => this.rules().find((rule) => rule.id === id)?.kind;
  private readonly parametersOf = (id: string, version: number) =>
    this.rules()
      .find((rule) => rule.id === id)
      ?.versions.find((one) => one.version === version)?.parameters;

  private limitOf(id: string, version: number): string {
    const [kind, parameters] = [this.kindOf(id), this.parametersOf(id, version)];
    return kind && parameters ? ` Limit: ${small(summary(kind, parameters))}.` : '';
  }

  protected readonly hits = computed(() =>
    this.decision()
      .results.filter((result) => result.status === 'MATCHED')
      .sort((a, b) => b.points - a.points)
      .map((result) => ({
        id: result.ruleId,
        name: `${ruleName(result.ruleId)} v${String(result.version)}`,
        points: result.points,
        limit: this.limitOf(result.ruleId, result.version),
        parts: sentence(
          result,
          this.decision(),
          this.kindOf(result.ruleId),
          this.parametersOf(result.ruleId, result.version),
        ),
      })),
  );

  protected readonly found = computed(() =>
    this.alerts().map((alert) => ({
      id: alert.ruleId,
      name: `${ruleName(alert.ruleId)} v${String(alert.version)}`,
      limit: this.limitOf(alert.ruleId, alert.version),
      others: otherCustomers(alert).join(', '),
      parts: alertSentence(alert, this.kindOf(alert.ruleId), this.parametersOf(alert.ruleId, alert.version)),
    })),
  );

  protected readonly verdict = computed(() => {
    const { outcome, score, lateness } = this.decision();
    // Such a payment is held whatever its score is.
    const late = lateness === 'TOO_LATE' && bandOf(score, this.limits()) === 0;
    const text = `${outcome}, ${late ? 'because it came too late. The score is ' : ''}${gap(score, this.limits())}`;
    // On a phone the number is in the bands below, and the sentence fits on a line without it.
    const [limit = ''] = / of \d+$/.exec(text) ?? [];
    return { text: text.slice(0, text.length - limit.length), limit };
  });

  protected readonly rest = computed(() => {
    const { results, score } = this.decision();
    const sum = this.hits().reduce((total, hit) => total + hit.points, 0);
    const capped = sum > score ? `The points add up to ${String(sum)}, but 100 is the highest score. ` : '';
    const later =
      this.alerts().length === 0
        ? results
            .filter(askedLater)
            .map((result) => ` ${ruleName(result.ruleId)} v${String(result.version)} is asked later.`)
            .join('')
        : '';
    return capped + withoutMatch(results, this.kindOf, this.parametersOf) + later;
  });

  protected readonly scale = computed(() => bands(this.limits()));
  protected readonly columns = computed(() =>
    this.scale()
      .map((band) => `minmax(0, ${String(band.share)}fr)`)
      .join(' '),
  );
  /** The two gaps between the bands are 6 px wide and belong to no score. */
  protected readonly at = computed(() => {
    const score = this.decision().score;
    return `calc((100% - 12px) * ${String(score / 100)} + ${String(bandOf(score, this.limits()) * 6)}px)`;
  });
}
