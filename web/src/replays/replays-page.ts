import { Component, computed, effect, inject, input, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api } from '../api/api';
import type { ReplayRow, RuleView } from '../api/types';
import { live, type Live } from '../app/live';
import { Who } from '../app/who';
import { Comparison } from '../rules/comparison';
import { Button } from '../ui/button';
import { Freshness } from '../ui/freshness';
import { Loading } from '../ui/loading';
import { Note } from '../ui/note';
import { ofReplay } from '../words/comparison';
import { count, many } from '../words/number';
import { moment } from '../words/time';
import { ReplayForm } from './replay-form';
import { about, asked, headline, short, verdict } from './report';

/** Decides again about the past, to prove that nothing depends on luck or to try another version. */
@Component({
  selector: 'sp-replays-page',
  imports: [Button, Comparison, Freshness, Loading, Note, ReplayForm, RouterLink, Who],
  templateUrl: './replays-page.component.html',
})
export class ReplaysPage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);

  /** From the address: a number, "new", or empty for the newest one. */
  readonly id = input<string>('');

  protected readonly list: Live<ReplayRow[]> = live(
    () => 'all',
    () => this.api.replays(),
    (rows) => (rows?.some((row) => row.state === 'QUEUED' || row.state === 'RUNNING') ? 2_000 : 10_000),
  );
  protected readonly rules: Live<RuleView[]> = live(
    () => 'all',
    () => this.api.rules(),
  );
  private readonly number = computed(() => (/^\d{1,15}$/.test(this.id()) ? Number(this.id()) : undefined));
  protected readonly one: Live<ReplayRow> = live(
    this.number,
    (id) => this.api.replay(id),
    (row) => (row?.state === 'QUEUED' || row?.state === 'RUNNING' ? 1_000 : undefined),
  );

  protected readonly form = computed(() => this.id() === 'new');
  protected readonly missing = computed(
    () =>
      this.one.trouble()?.status === 404 ||
      (this.id() !== '' && this.id() !== 'new' && this.number() === undefined),
  );
  protected readonly verdict = computed(() => {
    const row = this.one.value();
    return row ? verdict(row) : undefined;
  });
  protected readonly compared = computed(() => {
    const row = this.one.value();
    return row?.report && row.version !== null ? ofReplay(row.version, row.report) : undefined;
  });
  protected readonly kind = computed(
    () => this.rules.value()?.find((rule) => rule.id === this.one.value()?.ruleId)?.kind,
  );

  protected readonly count = count;
  protected readonly many = many;
  protected readonly headline = headline;
  protected readonly about = about;
  protected readonly asked = asked;
  protected readonly short = short;
  protected readonly moment = (iso: string) => moment(iso);

  constructor() {
    effect(() => {
      const rows = this.list.value();
      if (this.id() !== '' || !rows) return;
      // The form has an address of its own, so it stays when somebody else starts the first one.
      const to = rows[0]?.id ?? 'new';
      untracked(() => void this.router.navigate(['/replays', to], { replaceUrl: true }));
    });
    // The list says the same as the page next to it.
    effect(() => {
      const row = this.one.value();
      if (!row) return;
      untracked(() => {
        const rows = this.list.value();
        const known = rows?.find((one) => one.id === row.id);
        if (rows && known && known.state !== row.state) {
          this.list.set(rows.map((one) => (one.id === row.id ? row : one)));
        }
      });
    });
  }

  protected started(row: ReplayRow): void {
    this.list.set([row, ...(this.list.value() ?? []).filter((one) => one.id !== row.id)]);
    void this.router.navigate(['/replays', row.id]);
  }

  protected cancelled(): void {
    void this.router.navigate(['/replays']);
  }
}
