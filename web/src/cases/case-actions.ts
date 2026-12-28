import {
  afterNextRender,
  Component,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { CaseView, Verdict } from '../api/types';
import { Button } from '../ui/button';
import { Note } from '../ui/note';
import { moment } from '../words/time';

const WORDS = { FRAUD: 'fraud', LEGITIMATE: 'legitimate' } as const;

/** What a person says about a case. */
@Component({
  selector: 'sp-case-actions',
  imports: [Button, Note],
  template: `
    @if (problem(); as problem) {
      <sp-note kind="bad" [head]="problem.head">{{ problem.text }}</sp-note>
    }
    @let one = case();
    @if (one.verdict; as verdict) {
      <div class="marked">
        <div class="mark-text" role="status">
          <strong>Marked as {{ words[verdict] }}</strong>
          <span>by {{ one.markedBy }}, {{ when(one.markedAt) }}</span>
        </div>
        <button #next spButton type="button" (click)="nextCase.emit()">Open next case</button>
        <button class="link" type="button" [disabled]="busy()" (click)="undo()">Undo mark</button>
      </div>
    } @else {
      <div class="choices">
        <button #first spButton type="button" [disabled]="busy()" (click)="mark('FRAUD')">
          Mark as fraud
        </button>
        <button spButton="secondary" type="button" [disabled]="busy()" (click)="mark('LEGITIMATE')">
          Mark as legitimate
        </button>
      </div>
    }
  `,
  host: { class: 'actions' },
})
export class CaseActions {
  private readonly api = inject(Api);
  private readonly injector = inject(Injector);
  readonly case = input.required<CaseView>();
  /** The case after a change, or as it is if somebody else was faster. */
  readonly changed = output<{ now: CaseView; mine: boolean }>();
  readonly nextCase = output();

  private readonly next = viewChild<string, ElementRef<HTMLElement>>('next', { read: ElementRef });
  private readonly first = viewChild<string, ElementRef<HTMLElement>>('first', { read: ElementRef });
  protected readonly words = WORDS;
  protected readonly busy = signal(false);
  protected readonly problem = signal<{ head: string; text: string } | undefined>(undefined);

  protected when(at: string | null): string {
    return at === null ? '' : moment(at);
  }

  protected mark(verdict: Verdict): void {
    const { transactionId, version } = this.case();
    void this.change(this.api.mark(transactionId, verdict, version), 'Your mark was not saved');
  }

  protected undo(): void {
    const { transactionId, version } = this.case();
    void this.change(this.api.undo(transactionId, version), 'The mark is still there');
  }

  private async change(answer: Promise<CaseView>, otherwise: string): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.problem.set(undefined);
    try {
      this.changed.emit({ now: await answer, mine: true });
    } catch (error) {
      const failure = Failure.of(error);
      if (failure.conflict) await this.somebodyElse(otherwise);
      else this.problem.set({ head: otherwise, text: `${failure.message} Try again.` });
    } finally {
      this.busy.set(false);
      // The button that was pressed is gone. The next step gets the focus.
      afterNextRender(() => (this.next() ?? this.first())?.nativeElement.focus(), {
        injector: this.injector,
      });
    }
  }

  /** Shows what the case is now instead of changing it a second time. */
  private async somebodyElse(otherwise: string): Promise<void> {
    let text = 'Somebody changed this case in the meantime.';
    try {
      const now = await this.api.case(this.case().transactionId);
      const last = now.events.at(-1);
      if (last) {
        text =
          last.action === 'UNDO'
            ? `${last.createdBy} took the mark back in the meantime.`
            : `${last.createdBy} marked this case as ${WORDS[last.action]} in the meantime.`;
      }
      this.changed.emit({ now, mine: false });
    } catch {
      text += ' It could not be loaded again.';
    }
    this.problem.set({ head: otherwise, text });
  }
}
