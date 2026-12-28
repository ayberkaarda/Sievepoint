import { Component, inject } from '@angular/core';
import { Session } from './session';

/** Whose key this is. On a wide screen in the header, on a phone at the end of the page. */
@Component({
  selector: 'sp-who',
  template: `
    @if (session.me(); as me) {
      <span class="name" [title]="me.keyName">{{ me.keyName }}, {{ me.role }}</span>
      <button class="link" type="button" (click)="session.signOut()">Sign out</button>
    }
  `,
})
export class Who {
  protected readonly session = inject(Session);
}
