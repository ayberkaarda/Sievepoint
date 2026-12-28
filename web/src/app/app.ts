import { afterNextRender, Component, DOCUMENT, effect, inject, Injector, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterOutlet } from '@angular/router';
import { filter } from 'rxjs';
import { Button } from '../ui/button';
import { PageHeader } from './page-header';
import { Session } from './session';

@Component({
  selector: 'sp-app',
  imports: [Button, PageHeader, RouterOutlet],
  template: `
    @if (session.me()) {
      <button class="skip" type="button" (click)="toMain()">Skip to the content</button>
    }
    <div class="frame" [class.bare]="!session.me()">
      @if (session.trouble(); as trouble) {
        <main id="main" class="page">
          <img class="logo" src="/logo.svg" alt="Sievepoint" width="176" height="28.39" />
          <h1 class="lead">No answer from the server.</h1>
          <p class="more" role="alert">{{ trouble.message }} Your key is still in this tab.</p>
          <p class="next"><button spButton type="button" (click)="again()">Try again</button></p>
        </main>
      } @else {
        @if (session.me()) {
          <sp-page-header />
        }
        <router-outlet />
      }
    </div>
  `,
})
export class App {
  protected readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  private path = '';

  constructor() {
    effect(() => {
      if (this.session.key() !== null) return;
      const from = untracked(() => this.router.url);
      if (!this.router.navigated || from.startsWith('/sign-in')) return;
      // Nothing of one key may be seen with the next one, so whoever signs out begins at the first page.
      const refused = untracked(() => this.session.refused());
      void this.router.navigate(['/sign-in'], { queryParams: refused ? { to: from } : {} });
    });

    // Whoever uses a keyboard or a screen reader begins at the top of the new page, too.
    this.router.events
      .pipe(
        filter((event) => event instanceof NavigationEnd),
        takeUntilDestroyed(),
      )
      .subscribe((event) => {
        const path = event.urlAfterRedirects.split(/[?#]/)[0]?.split('/')[1] ?? '';
        if (this.path !== '' && this.path !== path) {
          afterNextRender(
            () => {
              this.toMain();
            },
            { injector: this.injector },
          );
        }
        this.path = path;
      });
  }

  protected toMain(): void {
    this.document.getElementById('main')?.focus({ preventScroll: true });
  }

  protected again(): void {
    void this.session.restore();
  }
}
