import { computed, DestroyRef, DOCUMENT, inject, Injectable, signal } from '@angular/core';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { CaseItem, CaseView, Show } from '../api/types';

/** So many fit on a screen. The API sends 50 at once. */
export const PAGE = 10;
const EVERY = 5_000;

/**
 * The list of cases as somebody reads it. New ones are counted and not put on top until somebody asks for them, and
 * one that got a mark stays where it is.
 */
@Injectable()
export class CaseList {
  private readonly api = inject(Api);
  private readonly document = inject(DOCUMENT);
  private timer: ReturnType<typeof setTimeout> | undefined;
  private run = 0;
  /** Somebody has left the page or signed out. What is still on its way must not begin anything new. */
  private left = false;
  private next: string | null = null;

  readonly show = signal<Show>('OPEN');
  private readonly items = signal<CaseItem[] | undefined>(undefined);
  private readonly waiting = signal<CaseItem[]>([]);
  private readonly begin = signal(0);
  readonly open = signal<number | undefined>(undefined);
  /** Whether there is any case at all, with a mark or without. */
  readonly any = signal(true);
  readonly trouble = signal<Failure | undefined>(undefined);
  readonly turning = signal(false);

  readonly loaded = computed(() => this.items() !== undefined);
  readonly page = computed(() => (this.items() ?? []).slice(this.begin(), this.begin() + PAGE));
  readonly fresh = computed(() => this.waiting().length);
  readonly first = computed(() => this.begin() === 0);
  readonly last = signal(false);
  readonly range = computed(() => {
    const from = this.begin();
    const total = this.show() === 'OPEN' ? this.open() : undefined;
    const to = from + this.page().length;
    // Marks move the number of open cases below what the list still shows.
    return { from: from + 1, to, total: total !== undefined && total >= to ? total : undefined };
  });

  constructor() {
    const seen = () => {
      if (this.document.hidden) clearTimeout(this.timer);
      else void this.poll();
    };
    this.document.addEventListener('visibilitychange', seen);
    inject(DestroyRef).onDestroy(() => {
      this.left = true;
      this.run++;
      clearTimeout(this.timer);
      this.document.removeEventListener('visibilitychange', seen);
    });
  }

  /** Begins again at the top. */
  async load(show: Show = this.show()): Promise<void> {
    if (this.left) return;
    const mine = ++this.run;
    clearTimeout(this.timer);
    if (show !== this.show()) this.items.set(undefined);
    this.show.set(show);
    try {
      const view = await this.api.cases(show);
      if (mine !== this.run) return;
      const any = view.items.length > 0 || (await this.api.cases('ALL')).items.length > 0;
      if (mine !== this.run) return;
      this.items.set(view.items);
      this.any.set(any);
      this.open.set(view.open);
      this.next = view.next;
      this.waiting.set([]);
      this.turnTo(0);
      this.trouble.set(undefined);
    } catch (error) {
      if (mine !== this.run) return;
      this.trouble.set(Failure.of(error));
    }
    this.wait();
  }

  private wait(): void {
    clearTimeout(this.timer);
    if (!this.left && !this.document.hidden) this.timer = setTimeout(() => void this.poll(), EVERY);
  }

  /** Looks at the newest ones without changing the order of what is there. */
  private async poll(): Promise<void> {
    const items = this.items();
    if (items === undefined || items.length === 0) return this.load();
    const mine = ++this.run;
    clearTimeout(this.timer);
    try {
      const view = await this.api.cases(this.show());
      const gone = this.show() === 'OPEN' ? this.missing(view.items) : [];
      const changed = await Promise.all(gone.map((id) => this.api.case(id)));
      if (mine !== this.run) return;
      const known = new Map((this.items() ?? []).map((item) => [item.transactionId, item]));
      const oldest = (this.items() ?? []).at(-1)?.occurredAt ?? '';
      this.waiting.set(
        view.items.filter((item) => !known.has(item.transactionId) && item.occurredAt >= oldest),
      );
      view.items.forEach((item) => {
        this.put(item);
      });
      changed.forEach((one) => {
        this.put(one);
      });
      this.open.set(view.open);
      this.trouble.set(undefined);
    } catch (error) {
      if (mine !== this.run) return;
      this.trouble.set(Failure.of(error));
    }
    this.wait();
  }

  /** Open cases on the screen that are not open any more: somebody else has marked them. */
  private missing(newest: CaseItem[]): string[] {
    const oldest = newest.at(-1)?.occurredAt ?? '';
    const there = new Set(newest.map((item) => item.transactionId));
    return this.page()
      .filter((item) => item.verdict === null && item.occurredAt > oldest && !there.has(item.transactionId))
      .map((item) => item.transactionId);
  }

  /** Keeps a line and its place, with the mark that it has now. An older answer than the one we have is ignored. */
  put(change: Pick<CaseView, 'transactionId' | 'verdict' | 'version'>): void {
    const { transactionId, verdict, version } = change;
    this.items.update((items) =>
      items?.some((item) => item.transactionId === transactionId && item.version < version)
        ? items.map((item) => (item.transactionId === transactionId ? { ...item, verdict, version } : item))
        : items,
    );
  }

  /** After a mark of our own the number is right at once. */
  counted(change: number): void {
    // An answer that is on its way does not know about the mark.
    this.run++;
    this.wait();
    this.open.update((open) => (open === undefined ? open : Math.max(0, open + change)));
  }

  find(id: string): CaseItem | undefined {
    return this.items()?.find((item) => item.transactionId === id);
  }

  newer(): void {
    this.turnTo(Math.max(0, this.begin() - PAGE));
  }

  async older(): Promise<void> {
    const to = this.begin() + PAGE;
    if (to + PAGE > (this.items()?.length ?? 0) && !(await this.more())) return;
    this.turnTo(to);
  }

  private turnTo(begin: number): void {
    this.begin.set(begin);
    this.last.set(begin + PAGE >= (this.items()?.length ?? 0) && this.next === null);
  }

  /** Loads the next 50. Returns false if that did not work. */
  private async more(): Promise<boolean> {
    const [after, show] = [this.next, this.show()];
    if (after === null) return true;
    this.turning.set(true);
    try {
      const view = await this.api.cases(show, after);
      if (this.left || show !== this.show() || after !== this.next) return false;
      const known = new Set((this.items() ?? []).map((item) => item.transactionId));
      this.items.update((items) => [
        ...(items ?? []),
        ...view.items.filter((item) => !known.has(item.transactionId)),
      ]);
      this.next = view.next;
      return true;
    } catch (error) {
      this.trouble.set(Failure.of(error));
      return false;
    } finally {
      this.turning.set(false);
    }
  }

  /** The next case without a mark, first the older ones and then from the top. Turns the page to it. */
  async nextOpen(id: string): Promise<CaseItem | undefined> {
    for (;;) {
      const items = this.items() ?? [];
      const at = items.findIndex((item) => item.transactionId === id);
      const next = items.slice(at + 1).find((item) => item.verdict === null);
      if (next) return this.turnToItem(next);
      if (this.next === null || !(await this.more())) break;
    }
    if (this.left) return undefined;
    const above = (this.items() ?? []).find((item) => item.verdict === null && item.transactionId !== id);
    if (above) return this.turnToItem(above);
    await this.load('OPEN');
    return this.items()?.[0];
  }

  private turnToItem(item: CaseItem): CaseItem {
    const at = (this.items() ?? []).indexOf(item);
    this.turnTo(Math.floor(at / PAGE) * PAGE);
    return item;
  }
}
