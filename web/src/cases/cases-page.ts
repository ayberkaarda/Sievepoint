import {
  afterNextRender,
  Component,
  computed,
  DestroyRef,
  DOCUMENT,
  effect,
  inject,
  Injector,
  input,
  signal,
  untracked,
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api } from '../api/api';
import type { CaseView, Show } from '../api/types';
import { live, type Live } from '../app/live';
import { Who } from '../app/who';
import { Button } from '../ui/button';
import { Freshness } from '../ui/freshness';
import { Loading } from '../ui/loading';
import { Note } from '../ui/note';
import { count, many } from '../words/number';
import { lead } from '../words/sentences';
import { CaseActions } from './case-actions';
import { CaseList } from './case-list';
import { CaseRows } from './case-rows';
import { Circumstances } from './circumstances';
import { explained } from './explained';
import { Reasons } from './reasons';

const FILTERS: { show: Show; query: string | null; name: string }[] = [
  { show: 'OPEN', query: null, name: 'Open' },
  { show: 'MARKED', query: 'marked', name: 'Marked' },
  { show: 'ALL', query: 'all', name: 'All' },
];

/** The queue of the analysts: one case to read, and the others next to it. */
@Component({
  selector: 'sp-cases-page',
  imports: [Button, CaseActions, CaseRows, Circumstances, Freshness, Loading, Note, Reasons, RouterLink, Who],
  providers: [CaseList],
  templateUrl: './cases-page.component.html',
})
export class CasesPage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  private readonly life = inject(DestroyRef);
  protected readonly list = inject(CaseList);

  /** From the address. The number is empty if it only says /cases. */
  readonly id = input<string>('');
  readonly show = input<string>();

  protected readonly filters = FILTERS;
  protected readonly filter = computed(() => FILTERS.find((one) => one.query === (this.show() ?? null)));
  protected readonly selected = computed(() => (this.id() === '' ? undefined : this.id()));
  /** On a phone either the list or the case is there. */
  protected readonly listOpen = signal(false);
  protected readonly allMarked = signal(false);

  protected readonly explained = explained(this.selected);
  protected readonly case: Live<CaseView> = live(
    this.selected,
    (id) => this.api.case(id),
    (one) => (one === undefined && this.case.trouble()?.status === 404 ? undefined : 5_000),
  );

  /** Known from the list before the rest is loaded. */
  protected readonly head = computed(() => {
    const id = this.selected();
    const payment = this.explained.value()?.decision ?? (id === undefined ? undefined : this.list.find(id));
    return payment === undefined ? undefined : lead(payment);
  });
  protected readonly missing = computed(() => this.case.trouble()?.status === 404);
  protected readonly trouble = computed(
    () => this.explained.trouble() ?? (this.case.value() ? undefined : this.case.trouble()),
  );
  protected readonly title = computed(() => {
    const open = this.list.open();
    return open === undefined ? 'Cases' : many(open, 'open case');
  });
  protected readonly range = computed(() => {
    const { from, to, total } = this.list.range();
    return `${count(from)} to ${count(to)}${total === undefined ? '' : ` of ${count(total)}`}`;
  });

  constructor() {
    effect(() => {
      const show = this.filter()?.show ?? 'OPEN';
      untracked(() => void this.list.load(show));
    });
    // Whoever opens the page without a case reads the newest one.
    effect(() => {
      const [first] = this.list.page();
      if (first === undefined || this.selected() !== undefined || this.allMarked()) return;
      void this.router.navigate(['/cases', first.transactionId], {
        queryParamsHandling: 'preserve',
        replaceUrl: true,
      });
    });
    effect(() => {
      const one = this.case.value();
      if (one) this.list.put(one);
    });
    effect(() => {
      if (this.selected() !== undefined) this.allMarked.set(false);
    });
  }

  protected changed({ now, mine }: { now: CaseView; mine: boolean }): void {
    this.case.set(now);
    this.list.put(now);
    if (mine) this.list.counted(now.verdict === null ? 1 : -1);
  }

  protected async next(): Promise<void> {
    const next = await this.list.nextOpen(this.id());
    // Whoever has gone somewhere else in the meantime stays there.
    if (this.life.destroyed) return;
    if (next === undefined) this.allMarked.set(true);
    // Among the marked ones there is no next one, so the list shows the open ones again.
    const show = this.list.show() === 'OPEN' ? null : this.show();
    await this.router.navigate(next ? ['/cases', next.transactionId] : ['/cases'], { queryParams: { show } });
    this.read();
  }

  protected picked(): void {
    this.listOpen.set(false);
  }

  protected toggle(): void {
    this.listOpen.update((open) => !open);
    this.document.defaultView?.scrollTo({ top: 0 });
  }

  /** Moves whoever uses a keyboard to the beginning of the case. */
  private read(): void {
    afterNextRender(() => this.document.getElementById('main')?.focus({ preventScroll: true }), {
      injector: this.injector,
    });
  }

  protected async again(): Promise<void> {
    await Promise.all([this.explained.refresh(), this.case.refresh()]);
  }
}
