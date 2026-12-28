import { Component, ElementRef, afterNextRender, input, output, viewChild } from '@angular/core';
import { Button } from '../ui/button';
import type { Line } from '../words/rules';

/** What somebody is about to do, with both sides next to each other. */
export interface Question {
  title: string;
  text: string;
  /** What is above the lines: "Matches when" */
  subject: string;
  now: string;
  then: string;
  lines: (Line & { then: string })[];
  effect: string;
  keep: string;
  yes: string;
  doing: string;
  back: boolean;
}

/** Two lists of the same lines, with what is different. */
export function sideBySide(now: Line[], then: Line[]): Question['lines'] {
  return then.map((line, i) => ({
    label: line.label,
    value: now[i]?.value ?? 'not asked',
    then: line.value,
  }));
}

@Component({
  selector: 'sp-confirm',
  imports: [Button],
  template: `
    @let ask = question();
    <dialog
      #dialog
      class="dialog"
      role="alertdialog"
      aria-labelledby="ask-title"
      aria-describedby="ask-text"
      (cancel)="escape($event)"
    >
      <h2 id="ask-title">{{ ask.title }}</h2>
      <div id="ask-text">
        <p>{{ ask.text }}</p>
        <table>
          <thead>
            <tr>
              <th scope="col">{{ ask.subject }}</th>
              <th scope="col">{{ ask.now }}</th>
              <th scope="col">{{ ask.then }}</th>
            </tr>
          </thead>
          <tbody>
            @for (line of ask.lines; track line.label) {
              <tr>
                <th scope="row">{{ line.label }}</th>
                <td>{{ line.value }}</td>
                <td>
                  <span [class.other]="line.value !== line.then">{{ line.then }}</span>
                </td>
              </tr>
            }
          </tbody>
        </table>
        <p class="effect">{{ ask.effect }}</p>
      </div>
      <div class="answers">
        <button spButton="calm" type="button" autofocus [disabled]="busy()" (click)="close()">
          {{ ask.keep }}
        </button>
        <button
          [spButton]="ask.back ? 'secondary' : 'primary'"
          [back]="ask.back"
          type="button"
          [disabled]="busy()"
          (click)="yes.emit()"
        >
          {{ busy() ? ask.doing : ask.yes }}
        </button>
      </div>
    </dialog>
  `,
})
export class Confirm {
  readonly question = input.required<Question>();
  readonly busy = input(false);
  readonly yes = output();
  readonly no = output();
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  constructor() {
    // The browser keeps the focus inside and gives it back afterwards.
    afterNextRender(() => {
      this.dialog().nativeElement.showModal();
    });
  }

  protected escape(event: Event): void {
    event.preventDefault();
    if (!this.busy()) this.close();
  }

  protected close(): void {
    this.dialog().nativeElement.close();
    this.no.emit();
  }
}
