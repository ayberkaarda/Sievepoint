import { computed, inject, Service, signal } from '@angular/core';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { Me, Role } from '../api/types';

const PLACE = 'sievepoint.key';
const ROLES: Role[] = ['READER', 'ANALYST', 'ADMIN'];

/** The API key of this tab and what it may do. See docs/adr/0015. */
@Service()
export class Session {
  private readonly api = inject(Api);
  private readonly stored = signal(sessionStorage.getItem(PLACE));

  readonly key = this.stored.asReadonly();
  readonly me = signal<Me | undefined>(undefined);
  /** The key could not be checked, which does not mean that it is wrong. */
  readonly trouble = signal<Failure | undefined>(undefined);
  /** The service has refused a key that worked before. */
  readonly refused = signal(false);

  readonly analyst = computed(() => this.may('ANALYST'));
  readonly admin = computed(() => this.may('ADMIN'));
  /** The first page that this key may see. */
  readonly home = computed(() => (this.analyst() ? '/cases' : '/rules'));

  private may(role: Role): boolean {
    const me = this.me();
    return me !== undefined && ROLES.indexOf(me.role) >= ROLES.indexOf(role);
  }

  /** After a reload the key is still there, but nobody knows whether it still works. */
  async restore(): Promise<void> {
    if (this.stored() === null) return;
    this.trouble.set(undefined);
    try {
      this.me.set(await this.api.me());
    } catch (error) {
      const failure = Failure.of(error);
      if (failure.status !== 401) this.trouble.set(failure);
    }
  }

  async signIn(key: string): Promise<void> {
    this.stored.set(key);
    try {
      this.me.set(await this.api.me());
      sessionStorage.setItem(PLACE, key);
      this.refused.set(false);
    } catch (error) {
      this.stored.set(null);
      throw error;
    }
  }

  signOut(): void {
    sessionStorage.removeItem(PLACE);
    this.stored.set(null);
    this.me.set(undefined);
    this.refused.set(false);
  }

  /** The key was revoked while somebody worked with it. */
  end(): void {
    const worked = this.me() !== undefined;
    this.signOut();
    this.refused.set(worked);
  }
}
