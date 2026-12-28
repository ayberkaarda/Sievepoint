import { Component, ElementRef, inject, input } from '@angular/core';

/** How things are, or what came of a change. */
@Component({
  selector: 'sp-note',
  template: `
    @switch (kind()) {
      @case ('calm') {
        <svg aria-hidden="true" width="22" height="22" viewBox="0 0 22 22">
          <circle cx="11" cy="12" r="6" />
        </svg>
      }
      @case ('ok') {
        <svg class="tick" aria-hidden="true" width="22" height="22" viewBox="0 0 22 22">
          <path d="m3.5 12.5 5 5 10-11" />
        </svg>
      }
      @case ('bad') {
        <svg class="sign" aria-hidden="true" width="22" height="22" viewBox="0 0 22 22">
          <path d="M11 1.5 21.5 20.5H.5z" />
          <path class="mark" d="M11 8v6M11 15.8v2.2" />
        </svg>
      }
    }
    <div>
      <strong>{{ head() }}</strong>
      <span><ng-content /></span>
    </div>
  `,
  host: {
    class: 'note',
    '[class]': 'kind()',
    tabindex: '-1',
    '[attr.role]': 'kind() === "bad" ? "alert" : "status"',
  },
})
export class Note {
  readonly kind = input<'calm' | 'ok' | 'bad'>('calm');
  readonly head = input.required<string>();
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  /** The button that was pressed is gone, so the result gets the focus. */
  focus(): void {
    this.host.nativeElement.focus();
  }
}
