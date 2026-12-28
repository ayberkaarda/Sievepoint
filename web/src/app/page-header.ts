import { Component, inject } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { Session } from './session';
import { Who } from './who';

@Component({
  selector: 'sp-page-header',
  imports: [RouterLink, RouterLinkActive, Who],
  template: `
    <header class="header">
      <a class="home" [routerLink]="session.home()" aria-label="Sievepoint, first page">
        <img src="/logo.svg" alt="" width="176" height="28.39" />
      </a>
      <nav class="nav" aria-label="Main">
        @if (session.analyst()) {
          <a routerLink="/cases" routerLinkActive="here" ariaCurrentWhenActive="page"><span>Cases</span></a>
        }
        <a routerLink="/rules" routerLinkActive="here" ariaCurrentWhenActive="page"><span>Rules</span></a>
        @if (session.analyst()) {
          <a routerLink="/replays" routerLinkActive="here" ariaCurrentWhenActive="page"
            ><span>Replays</span></a
          >
        }
      </nav>
      <sp-who />
    </header>
  `,
})
export class PageHeader {
  protected readonly session = inject(Session);
}
