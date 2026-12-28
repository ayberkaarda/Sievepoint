import {
  Component,
  computed,
  DestroyRef,
  inject,
  input,
  linkedSignal,
  output,
  signal,
  untracked,
} from '@angular/core';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { AddedView, Parameters, RuleView } from '../api/types';
import { Button } from '../ui/button';
import { Note } from '../ui/note';
import { fields, POINTS, read, typed, type Field } from '../words/rules';
import { ruleName, small } from '../words/text';

/** Another version of a rule. It begins with the numbers of the live one, because most changes are small. */
@Component({
  selector: 'sp-version-form',
  imports: [Button, Note],
  template: `
    <form class="form" novalidate (submit)="save($event)">
      @if (rule().kind === 'VELOCITY') {
        <fieldset class="choice">
          <legend>What is counted</legend>
          @for (one of measures; track one.value) {
            <label>
              <input
                type="radio"
                name="measure"
                [value]="one.value"
                [checked]="measure() === one.value"
                (change)="measured(one.value)"
              />
              <span>{{ one.name }}</span>
            </label>
          }
        </fieldset>
      }
      @for (field of all(); track field.name) {
        @let problem = shown()[field.name];
        <div class="field" [class.wrong]="problem">
          <label [attr.for]="'field-' + field.name">{{ field.label }}</label>
          <div class="line">
            <input
              [id]="'field-' + field.name"
              type="text"
              inputmode="decimal"
              autocomplete="off"
              maxlength="20"
              [value]="texts()[field.name] ?? ''"
              [attr.aria-invalid]="problem ? 'true' : null"
              [attr.aria-describedby]="'hint-' + field.name"
              (input)="write(field.name, $event)"
            />
            <span class="unit">{{ field.unit }}</span>
          </div>
          <p class="hint" [id]="'hint-' + field.name">{{ problem ?? field.hint }}</p>
        </div>
      }
      <div class="field wide">
        <label for="field-note">Why</label>
        <input
          id="field-note"
          type="text"
          maxlength="500"
          [value]="note()"
          (input)="note.set(value($event))"
        />
        <p class="hint">Whoever looks at the versions later reads this</p>
      </div>
      @if (trouble(); as trouble) {
        @if (trouble.unanswered) {
          <sp-note kind="bad" head="It is not known whether the version was saved"
            >{{ trouble.message }} Look at the versions of this rule before you try again.</sp-note
          >
        } @else {
          <sp-note kind="bad" head="The version was not saved">{{ trouble.message }}</sp-note>
        }
      }
      <div class="buttons">
        <button spButton type="submit" [disabled]="busy()">Save as a draft</button>
        <button class="link" type="button" (click)="cancelled.emit()">Cancel</button>
      </div>
    </form>
  `,
})
export class VersionForm {
  private readonly api = inject(Api);
  private readonly life = inject(DestroyRef);
  readonly rule = input.required<RuleView>();
  readonly saved = output<AddedView>();
  /** Nobody knows whether there is a new version, so the page has to look again. */
  readonly unsure = output();
  readonly cancelled = output();

  protected readonly measures = [
    { value: 'COUNT', name: 'The number of payments' },
    { value: 'SUM_CENTS', name: 'Their sum' },
  ];

  private readonly id = computed(() => this.rule().id);
  /** The rule as it was at the beginning. A poll in the background must not touch what somebody has typed. */
  private readonly start = computed(() => {
    this.id();
    return untracked(this.rule);
  });
  private readonly model = computed(() => {
    const { versions, liveVersion } = this.start();
    return versions.find((one) => one.version === liveVersion) ?? versions[0];
  });
  protected readonly measure = linkedSignal(() => this.model()?.parameters['measure'] ?? 'COUNT');
  protected readonly all = computed((): Field[] => [
    ...fields(this.rule().kind, { measure: this.measure() }),
    POINTS,
  ]);
  protected readonly texts = linkedSignal<Record<string, string>>(() => {
    const model = this.model();
    const start = { ...model?.parameters, points: String(model?.points ?? '') } as Record<string, string>;
    return Object.fromEntries(
      [...fields(this.start().kind, model?.parameters ?? {}), POINTS].map((field) => [
        field.name,
        typed(field, start[field.name]),
      ]),
    );
  });
  protected readonly note = signal('');
  protected readonly busy = signal(false);
  protected readonly trouble = signal<Failure | undefined>(undefined);
  /** Problems are shown after the first try, and then disappear as soon as they are solved. */
  private readonly tried = signal(false);
  private readonly answers = computed(() =>
    this.all().map((field) => ({ field, answer: read(field, this.texts()[field.name] ?? '') })),
  );
  protected readonly shown = computed((): Record<string, string | undefined> =>
    this.tried()
      ? Object.fromEntries(
          this.answers().map(({ field, answer }) => [
            field.name,
            'problem' in answer ? answer.problem : undefined,
          ]),
        )
      : {},
  );

  /** For the title of the page. */
  static title(rule: RuleView): string {
    return `Another version of ${small(ruleName(rule.id))}`;
  }

  protected value(event: Event): string {
    return (event.target as HTMLInputElement).value;
  }

  protected write(name: string, event: Event): void {
    this.texts.update((texts) => ({ ...texts, [name]: this.value(event) }));
  }

  /** "5" payments are not "5" euros. */
  protected measured(measure: string): void {
    this.measure.set(measure);
    this.texts.update((texts) => ({ ...texts, atLeast: '' }));
  }

  protected async save(event: Event): Promise<void> {
    event.preventDefault();
    if (this.busy()) return;
    this.tried.set(true);
    const wrong = this.answers().find(({ answer }) => 'problem' in answer);
    if (wrong) {
      document.getElementById(`field-${wrong.field.name}`)?.focus();
      return;
    }
    const numbers = Object.fromEntries(
      this.answers().map(({ field, answer }) => [field.name, 'raw' in answer ? String(answer.raw) : '']),
    );
    const { points, ...parameters }: Parameters = numbers;
    if (this.rule().kind === 'VELOCITY') parameters['measure'] = this.measure();
    this.busy.set(true);
    this.trouble.set(undefined);
    try {
      const added = await this.api.addVersion(this.rule().id, Number(points), parameters, this.note().trim());
      if (!this.life.destroyed) this.saved.emit(added);
      // It stays busy, because the page goes on and a second click would make a second version.
    } catch (error) {
      if (this.life.destroyed) return;
      const failure = Failure.of(error);
      this.trouble.set(failure);
      this.busy.set(false);
      if (failure.unanswered) this.unsure.emit();
    }
  }
}
