import { afterNextRender, Component, ElementRef, inject, input, signal, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import { Failure } from '../api/failure';
import { Session } from '../app/session';
import { Button } from '../ui/button';

/** The only page that nobody needs a key for. */
@Component({
  selector: 'sp-sign-in-page',
  imports: [Button],
  template: `
    <main id="main" class="page sign-in" tabindex="-1">
      <img class="logo" src="/logo.svg" alt="Sievepoint" width="176" height="28.39" />
      <h1 class="lead">Every decision shows its rule.</h1>
      <p class="intro">Sign in with an API key. It decides what you see: rules, cases, or both.</p>
      <form class="form" novalidate (submit)="signIn($event)">
        <div class="field wide" [class.wrong]="problem()">
          <label for="key">API key</label>
          <input
            #key
            id="key"
            class="mono"
            type="password"
            name="key"
            autocomplete="current-password"
            autocapitalize="none"
            spellcheck="false"
            maxlength="200"
            aria-describedby="key-hint"
            [attr.aria-invalid]="problem() ? 'true' : null"
          />
          <p class="hint" id="key-hint" role="status">
            {{ problem() ?? 'It stays in this tab until you sign out or close it.' }}
          </p>
        </div>
        <div class="buttons">
          <button spButton type="submit" [disabled]="busy()">{{ busy() ? 'Signing in' : 'Sign in' }}</button>
        </div>
      </form>
    </main>
    <div class="panel sieve" aria-hidden="true"><img src="/sieve.svg" alt="" /></div>
  `,
})
export class SignInPage {
  private readonly session = inject(Session);
  private readonly router = inject(Router);
  /** Where somebody wanted to go. */
  readonly to = input<string>();
  private readonly key = viewChild.required<ElementRef<HTMLInputElement>>('key');

  protected readonly busy = signal(false);
  protected readonly problem = signal<string | undefined>(
    this.session.refused() ? 'The key does not work any more. It may have been revoked.' : undefined,
  );

  constructor() {
    if (this.session.me()) void this.router.navigateByUrl(this.session.home(), { replaceUrl: true });
    afterNextRender(() => {
      this.key().nativeElement.focus();
    });
  }

  protected async signIn(event: Event): Promise<void> {
    event.preventDefault();
    if (this.busy()) return;
    const key = this.key().nativeElement.value.trim();
    if (key === '') {
      this.fail('Paste or type the key first.');
      return;
    }
    this.busy.set(true);
    try {
      // A header cannot have anything else in it, and no key has.
      if (!/^[\x21-\x7e]+$/.test(key)) throw new Failure(401, 'unauthenticated', '');
      await this.session.signIn(key);
      await this.router.navigateByUrl(this.wanted(), { replaceUrl: true });
    } catch (error) {
      const failure = Failure.of(error);
      this.fail(failure.status === 401 ? 'This key does not work.' : `${failure.message} Try again.`);
    } finally {
      this.busy.set(false);
    }
  }

  private fail(problem: string): void {
    this.problem.set(problem);
    this.key().nativeElement.focus();
  }

  /** Only pages of this console. "//elsewhere" would be another site. */
  private wanted(): string {
    const to = this.to() ?? '';
    return /^\/(?!\/|sign-in)/.test(to) && !to.includes('\\') ? to : this.session.home();
  }
}
