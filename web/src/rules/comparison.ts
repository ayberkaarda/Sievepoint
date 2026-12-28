import { Component, computed, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { ExampleView, Kind } from '../api/types';
import { amongDisagreements, changed, disagreements, type Compared } from '../words/comparison';
import { count, euro, many, times } from '../words/number';
import { outcomeWord } from '../words/sentences';
import { moment, span } from '../words/time';

interface Example {
  id: string;
  /** What the version that matched looked at. */
  values: [string, string];
  matched: string;
  score: string;
  label: string;
}

/** What another version would have changed, and who was right. From a shadow run or a replay. */
@Component({
  selector: 'sp-comparison',
  imports: [RouterLink],
  template: `
    @let it = compared();
    <ol class="reasons changes">
      @for (change of changes(); track change.key; let first = $first) {
        <li>
          <span class="points">{{ count(change.payments) }}</span>
          <div>
            <p class="say">
              {{ first ? (change.payments === 1 ? 'payment ' : 'payments ') : '' }}would have gone from
              {{ change.from }} to <strong>{{ change.to }}</strong>.
            </p>
            @if (change.why) {
              <p class="source">{{ change.why }}</p>
            }
          </div>
        </li>
      }
      <li class="total">
        <span class="points">{{ count(all()) }}</span>
        <p class="say">{{ sum() }}</p>
        <div class="rest">
          @if (kept(); as kept) {
            <p class="source">{{ kept }}</p>
          }
        </div>
      </li>
    </ol>

    <h2 class="title">{{ it.alone ? 'Was it right?' : 'Who was right when they disagreed?' }}</h2>
    @if (it.alone) {
      <p class="right">
        No version was live next to v{{ it.candidate }}. It matched
        {{ many(it.onlyCandidate.payments, 'payment') }}, and
        <mark>{{ count(it.onlyCandidate.fraud) }}</mark> of them
        {{ it.onlyCandidate.fraud === 1 ? 'was' : 'were' }} labelled fraud. Of the
        {{ count(it.neither.payments) }} others, {{ count(it.neither.fraud) }}
        {{ it.neither.fraud === 1 ? 'was' : 'were' }}.
      </p>
    } @else if (disagreements() === 0) {
      <p class="right">They matched the same payments, so neither was more right than the other.</p>
    } @else {
      <p class="right">
        @if (it.onlyLive.payments === 0) {
          v{{ it.candidate }} matched everything that {{ it.live }} matched, and
          {{ many(it.onlyCandidate.payments, 'payment') }} more.
          <mark>{{ count(it.onlyCandidate.fraud) }}</mark> of them
          {{ it.onlyCandidate.fraud === 1 ? 'was' : 'were' }} labelled fraud.
        } @else if (it.onlyCandidate.payments === 0) {
          v{{ it.candidate }} matched nothing new. Only {{ it.live }} matched
          {{ many(it.onlyLive.payments, 'payment') }}, and <mark>{{ count(it.onlyLive.fraud) }}</mark> of them
          {{ it.onlyLive.fraud === 1 ? 'was' : 'were' }} labelled fraud.
        } @else {
          Only {{ it.live }} matched {{ many(it.onlyLive.payments, 'payment') }}, and
          <mark>{{ count(it.onlyLive.fraud) }}</mark> of them
          {{ it.onlyLive.fraud === 1 ? 'was' : 'were' }} labelled fraud. Only v{{ it.candidate }} matched
          {{ count(it.onlyCandidate.payments) }}, and <mark>{{ count(it.onlyCandidate.fraud) }}</mark>
          {{ it.onlyCandidate.fraud === 1 ? 'was' : 'were' }}.
        }
      </p>
    }
    @if (!it.alone) {
      <table class="square">
        <caption class="hidden">
          Payments by which version matched them, and how many were labelled fraud
        </caption>
        <thead>
          <tr>
            <td></td>
            <th scope="col">v{{ it.candidate }} matched</th>
            <th scope="col">v{{ it.candidate }} did not</th>
          </tr>
        </thead>
        <tbody>
          @for (row of square(); track row.name) {
            <tr>
              <th scope="row">{{ row.name }}</th>
              @for (cell of row.cells; track $index) {
                <td [class.differ]="cell.differ">
                  <strong>{{ count(cell.payments) }}</strong>
                  <span>{{ count(cell.fraud) }} fraud</span>
                </td>
              }
            </tr>
          }
        </tbody>
      </table>
    }
    <p class="labels">
      Fraud is what the labels say, and not what people marked here. In the demo they come from the generator,
      so they do not predict real results.
    </p>

    @if (rows().length > 0) {
      <button
        class="button calm more-examples"
        type="button"
        [attr.aria-expanded]="open()"
        (click)="toggle()"
      >
        {{ open() ? 'Hide the examples' : 'Show ' + many(rows().length, 'example') }}
      </button>
      <div class="examples" [class.open]="open()" tabindex="0" role="region" aria-label="Examples">
        <table>
          <thead>
            <tr>
              <th scope="col">{{ rows().length }} of the {{ count(disagreements()) }}</th>
              <th scope="col">{{ columns()[0] }}</th>
              <th scope="col" [class.number]="numbers()">{{ columns()[1] }}</th>
              <th scope="col">Matched</th>
              <th scope="col">Label</th>
              <th scope="col">Score, {{ it.live }} then v{{ it.candidate }}</th>
            </tr>
          </thead>
          <tbody>
            @for (row of rows(); track row.id) {
              <tr>
                <th scope="row">
                  <a [routerLink]="['/payments', row.id]">{{ row.id }}</a>
                </th>
                <td>{{ row.values[0] }}</td>
                <td [class.number]="numbers()">{{ row.values[1] }}</td>
                <td>{{ row.matched }}</td>
                <td>{{ row.label }}</td>
                <td>{{ row.score }}</td>
              </tr>
            }
          </tbody>
        </table>
      </div>
    }
  `,
})
export class Comparison {
  readonly compared = input.required<Compared>();
  readonly kind = input<Kind>();
  readonly examples = input<ExampleView[]>([]);
  /** On a phone the examples are closed at first. */
  protected readonly open = signal(false);

  protected readonly count = count;
  protected readonly many = many;
  protected readonly all = computed(() => changed(this.compared()));
  protected readonly disagreements = computed(() => disagreements(this.compared()));
  protected readonly changes = computed(() =>
    this.compared().changes.map((change) => ({
      key: `${change.from}>${change.to}`,
      payments: change.payments,
      from: outcomeWord(change.from),
      to: outcomeWord(change.to),
      why: change.why,
    })),
  );

  protected readonly sum = computed(() => {
    const [all, disagreed] = [this.all(), this.disagreements()];
    const outcomes =
      all === 0 ? 'outcomes would have changed' : all === 1 ? 'outcome changed' : 'outcomes changed';
    return disagreed === 0 || !this.within()
      ? `${outcomes}.`
      : `${outcomes}, out of ${this.cases(disagreed)}.`;
  });
  /** Unknown for a replay. */
  private readonly among = computed(() => amongDisagreements(this.compared()));
  /** Versions with other points can change an outcome without a disagreement. */
  private readonly within = computed(() => this.among() === this.all());
  protected readonly kept = computed(() => {
    const among = this.among();
    const others = among === undefined ? 0 : this.disagreements() - among;
    if (others === 0) return '';
    const which = !this.within() || others === 1 ? this.cases(others) : count(others);
    const all = !this.within() || others === 1 ? '' : this.all() === 0 ? 'all ' : 'the other ';
    return `In ${all}${which} the outcome stayed the same.`;
  });
  private cases(value: number): string {
    return this.compared().alone ? many(value, 'match', 'matches') : many(value, 'disagreement');
  }

  protected readonly square = computed(() => {
    const it = this.compared();
    const live = it.live.charAt(0).toUpperCase() + it.live.slice(1);
    return [
      {
        name: `${it.live.startsWith('v') ? it.live : live} matched`,
        cells: [
          { ...it.both, differ: false },
          { ...it.onlyLive, differ: true },
        ],
      },
      {
        name: `${it.live.startsWith('v') ? it.live : live} did not`,
        cells: [
          { ...it.onlyCandidate, differ: true },
          { ...it.neither, differ: false },
        ],
      },
    ];
  });

  protected readonly columns = computed((): [string, string] => {
    switch (this.kind()) {
      case 'TRAVEL':
        return ['Trip', 'Speed'];
      case 'VELOCITY':
        return ['Payments', 'Sum'];
      case 'SPENDING':
        return ['Amount', 'Times the usual'];
      case 'NEW_DEVICE':
        return ['Device', 'Known for'];
      default:
        return ['Amount', 'City'];
    }
  });

  protected readonly numbers = computed(() => ['TRAVEL', 'VELOCITY', 'SPENDING'].includes(this.kind() ?? ''));

  protected readonly rows = computed((): Example[] => {
    const it = this.compared();
    return this.examples().map((example) => ({
      id: example.transactionId,
      values: this.values(example),
      matched: `Only ${example.onlyCandidate ? `v${String(it.candidate)}` : it.live}`,
      score: `${String(example.liveScore)} to ${String(example.score)}, ${example.outcome}`,
      label: example.fraud === null ? 'Not fraud' : 'Fraud',
    }));
  });

  private values(example: ExampleView): [string, string] {
    const fact = (name: string) => Number(example.facts[name] ?? 0);
    switch (this.kind()) {
      case 'TRAVEL':
        return [
          `${count(fact('metres') / 1000)} km in ${span(fact('seconds'))}`,
          `${count(fact('kmh'))} km/h`,
        ];
      case 'VELOCITY':
        return [count(fact('payments')), euro(fact('sumCents'))];
      case 'SPENDING':
        return [euro(fact('amountCents')), `${times(fact('percent'))}×`];
      case 'NEW_DEVICE':
        return [example.facts['device'] ?? '', span(fact('knownSeconds'))];
      default:
        return [euro(example.amountCents), `${example.city}, ${moment(example.occurredAt)}`];
    }
  }

  protected toggle(): void {
    this.open.update((open) => !open);
  }
}
