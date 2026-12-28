import { Component, input, output } from '@angular/core';
import type { Failure } from '../api/failure';
import { Button } from './button';
import { Note } from './note';

/** In place of something that is not there yet. Says nothing at first, because most answers are faster than reading. */
@Component({
  selector: 'sp-loading',
  imports: [Button, Note],
  template: `
    @if (trouble(); as failure) {
      <sp-note kind="bad" [head]="what() + ' could not be loaded'">{{ failure.message }}</sp-note>
      <button spButton="calm" type="button" (click)="again.emit()">Try again</button>
    } @else {
      <p class="wait" role="status">Loading</p>
    }
  `,
  host: { class: 'loading' },
})
export class Loading {
  readonly what = input.required<string>();
  readonly trouble = input<Failure>();
  readonly again = output();
}
