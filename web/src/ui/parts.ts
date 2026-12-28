import { Component, input } from '@angular/core';
import type { Part } from '../words/sentences';

/** A sentence in which the values that were recorded stand out. */
@Component({
  selector: 'sp-parts',
  template: `
    @for (part of parts(); track $index) {
      <!-- Bound, because a line break in this file would become a space in the sentence. -->
      @if (part.recorded) {
        <mark [textContent]="part.text"></mark>
      } @else {
        <span [textContent]="part.text"></span>
      }
    }
  `,
})
export class Parts {
  readonly parts = input.required<Part[]>();
}
