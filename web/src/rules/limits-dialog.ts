import {
  afterNextRender,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { RulesetView } from '../api/types';
import { Button } from '../ui/button';
import { Note } from '../ui/note';
import { parse } from '../words/number';
import { bands, limitsProblem } from '../words/score';

/** Other scores for review and decline, next to what is live. */
@Component({
  selector: 'sp-limits-dialog',
  imports: [Button, Note],
  template: `
    <dialog
      #dialog
      class="dialog"
      aria-labelledby="limits-title"
      aria-describedby="limits-text"
      (cancel)="escape($event)"
    >
      <h2 id="limits-title">Change the two limits?</h2>
      <p id="limits-text">
        They count for every payment as soon as the change has reached the engines. Decisions already made
        keep the limits they had.
      </p>
      <form novalidate (submit)="save($event)">
        <table>
          <thead>
            <tr>
              <th scope="col">From this score on</th>
              <th scope="col">Now</th>
              <th scope="col">New</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <th scope="row"><label for="limit-review">REVIEW</label></th>
              <td>{{ now().review }}</td>
              <td>
                <input
                  id="limit-review"
                  type="text"
                  inputmode="numeric"
                  maxlength="3"
                  autocomplete="off"
                  autofocus
                  [value]="review()"
                  (input)="review.set(value($event))"
                  aria-describedby="limits-effect"
                  [attr.aria-invalid]="problem() ? 'true' : null"
                />
              </td>
            </tr>
            <tr>
              <th scope="row"><label for="limit-decline">DECLINE</label></th>
              <td>{{ now().decline }}</td>
              <td>
                <input
                  id="limit-decline"
                  type="text"
                  inputmode="numeric"
                  maxlength="3"
                  autocomplete="off"
                  [value]="decline()"
                  (input)="decline.set(value($event))"
                  aria-describedby="limits-effect"
                  [attr.aria-invalid]="problem() ? 'true' : null"
                />
              </td>
            </tr>
          </tbody>
        </table>
        <p class="effect" id="limits-effect" role="status">{{ effect() }}</p>
        @if (trouble(); as trouble) {
          <sp-note kind="bad" [head]="trouble.head">{{ trouble.text }}</sp-note>
        }
        <div class="answers">
          <button spButton="calm" type="button" [disabled]="busy()" (click)="close()">Keep them</button>
          <button spButton type="submit" [disabled]="busy() || same() || problem() !== undefined">
            {{ busy() ? 'Changing the limits' : 'Change the limits' }}
          </button>
        </div>
      </form>
    </dialog>
  `,
})
export class LimitsDialog {
  private readonly api = inject(Api);
  private readonly life = inject(DestroyRef);
  readonly ruleset = input.required<RulesetView>();
  readonly saved = output<RulesetView>();
  /** The limits are others than those on the page, or nobody knows, so the page has to look again. */
  readonly outdated = output();
  readonly closed = output();
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  /** What was live when the dialog opened, or after somebody else has changed it. */
  protected readonly now = signal({ revision: 0, review: 0, decline: 0 });
  protected readonly review = signal('');
  protected readonly decline = signal('');
  protected readonly busy = signal(false);
  protected readonly trouble = signal<{ head: string; text: string } | undefined>(undefined);

  private readonly typed = computed(() => ({ review: parse(this.review()), decline: parse(this.decline()) }));
  protected readonly problem = computed(() => limitsProblem(this.typed().review, this.typed().decline));
  protected readonly same = computed(
    () => this.typed().review === this.now().review && this.typed().decline === this.now().decline,
  );
  protected readonly effect = computed(() => {
    const { review, decline } = this.typed();
    const problem = this.problem();
    if (problem !== undefined || review === undefined || decline === undefined) return problem ?? '';
    if (this.same()) return 'These are the limits that are live.';
    const parts = bands({ review, decline }).map((band) => `${band.name} ${band.range}`);
    return `${parts.join(', ')}. Nobody has counted how many outcomes would change.`;
  });

  constructor() {
    afterNextRender(() => {
      const { review, decline } = this.ruleset();
      this.now.set(this.ruleset());
      this.review.set(String(review));
      this.decline.set(String(decline));
      this.dialog().nativeElement.showModal();
    });
  }

  protected value(event: Event): string {
    return (event.target as HTMLInputElement).value;
  }

  protected escape(event: Event): void {
    event.preventDefault();
    if (!this.busy()) this.close();
  }

  protected close(): void {
    this.dialog().nativeElement.close();
    this.closed.emit();
  }

  protected async save(event: Event): Promise<void> {
    event.preventDefault();
    const { review, decline } = this.typed();
    if (this.busy() || this.same() || this.problem() !== undefined) return;
    if (review === undefined || decline === undefined) return;
    this.busy.set(true);
    this.trouble.set(undefined);
    try {
      const ruleset = await this.api.limits(review, decline, this.now().revision);
      if (this.life.destroyed) return;
      this.dialog().nativeElement.close();
      this.saved.emit(ruleset);
    } catch (error) {
      await this.failed(Failure.of(error));
    } finally {
      this.busy.set(false);
    }
  }

  private async failed(failure: Failure): Promise<void> {
    const head = failure.unanswered
      ? 'It is not known whether the limits were changed'
      : 'The limits were not changed';
    if (!failure.conflict && !failure.unanswered) {
      this.trouble.set({ head, text: `${failure.message} Try again.` });
      return;
    }
    let advice = 'The column "Now" is up to date. Look at it and change the limits if you still want to.';
    try {
      const ruleset = await this.api.ruleset();
      if (this.life.destroyed) return;
      this.now.set(ruleset);
      this.outdated.emit();
    } catch {
      advice = 'The column "Now" may be old. Reload the page before you try again.';
    }
    this.trouble.set({ head, text: `${failure.message} ${advice}` });
  }
}
