import { Component, input } from '@angular/core';

/** The three buttons of the console: what one does, what one can do instead, and what stays as it is. */
@Component({
  // The browser knows what a button and a link are, so this only gives them their look.
  // eslint-disable-next-line @angular-eslint/component-selector
  selector: 'button[spButton], a[spButton]',
  template: `
    @if (back()) {
      <svg aria-hidden="true" width="18" height="18" viewBox="0 0 18 18">
        <path d="M6.5 2.5 2.5 6.5l4 4" />
        <path d="M3 6.5h8a4.5 4.5 0 0 1 0 9H6" />
      </svg>
    }
    <ng-content />
  `,
  host: { class: 'button', '[class]': 'spButton() || "primary"' },
})
export class Button {
  readonly spButton = input<'' | 'primary' | 'secondary' | 'calm'>('');
  /** With the arrow of a roll back. */
  readonly back = input(false);
}
