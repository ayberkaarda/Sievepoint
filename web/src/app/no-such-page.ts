import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Button } from '../ui/button';
import { Session } from './session';

@Component({
  selector: 'sp-no-such-page',
  imports: [Button, RouterLink],
  template: `
    <main id="main" class="page" tabindex="-1">
      <h1 class="lead">There is no such page.</h1>
      <p class="more">The address may be old, or something is missing in it.</p>
      <p class="next"><a spButton="secondary" [routerLink]="first">Go to the first page</a></p>
    </main>
  `,
})
export class NoSuchPage {
  protected readonly first = inject(Session).home();
}
