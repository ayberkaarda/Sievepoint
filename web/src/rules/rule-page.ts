import {
  afterNextRender,
  Component,
  computed,
  effect,
  inject,
  Injector,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api } from '../api/api';
import { Failure } from '../api/failure';
import type { ComparisonView, RuleView, RulesetView } from '../api/types';
import { live, type Live } from '../app/live';
import { Session } from '../app/session';
import { Who } from '../app/who';
import { Button } from '../ui/button';
import { Freshness } from '../ui/freshness';
import { Loading } from '../ui/loading';
import { Note } from '../ui/note';
import { changed, ofShadow } from '../words/comparison';
import { count, many } from '../words/number';
import { summary } from '../words/rules';
import { ruleName, small } from '../words/text';
import { clock, period } from '../words/time';
import { Comparison } from './comparison';
import { Confirm, type Question } from './confirm';
import { question } from './questions';
import { VersionForm } from './version-form';
import { VersionList, type Change } from './version-list';

interface Asked {
  change: Change;
  version: number;
  /** What was on the screen. If the rules are others by now, the service refuses the change. */
  revision: number;
  rule: RuleView;
}

interface News {
  kind: 'ok' | 'bad';
  head: string;
  text: string;
  /** It is old as soon as there is a newer one. */
  revision?: number;
}

/** One rule: what a version in shadow would have changed, and all versions with what can be done with them. */
@Component({
  selector: 'sp-rule-page',
  imports: [Button, Comparison, Confirm, Freshness, Loading, Note, RouterLink, VersionForm, VersionList, Who],
  templateUrl: './rule-page.component.html',
})
export class RulePage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  protected readonly session = inject(Session);

  readonly id = input.required<string>();
  /** The version to compare, from the address. Otherwise the one in shadow. */
  readonly compare = input<string>();
  /** Set if the address ends with /new. */
  readonly add = input<string>();

  private readonly note = viewChild('news', { read: Note });

  /** The rule and the revision that belongs to it. */
  protected readonly both: Live<{ rule: RuleView; ruleset: RulesetView }> = live(
    this.id,
    async (id) => {
      const [ruleset, rule] = await Promise.all([this.api.ruleset(), this.api.rule(id)]);
      return { rule, ruleset };
    },
    () => 5_000,
  );
  protected readonly rule = computed(() => this.both.value()?.rule);
  protected readonly missing = computed(() => this.both.trouble()?.status === 404);

  /** The version whose shadow run is shown. */
  protected readonly candidate = computed(() => {
    const rule = this.rule();
    if (!rule) return undefined;
    const wanted = Number(this.compare());
    const ran = rule.versions.filter((one) => one.shadowPeriods.length > 0);
    const begin = (periods: { from: string }[]) => periods.at(-1)?.from ?? '';
    return (
      ran.find((one) => one.version === wanted) ??
      ran.find((one) => one.version === rule.shadowVersion) ??
      [...ran].sort((a, b) => begin(b.shadowPeriods).localeCompare(begin(a.shadowPeriods)))[0]
    );
  });
  private readonly pair = computed(() => {
    const [id, candidate] = [this.id(), this.candidate()?.version];
    return candidate === undefined ? undefined : `${id}/${String(candidate)}`;
  });
  protected readonly comparison: Live<ComparisonView> = live(
    this.pair,
    (pair) => this.api.comparison(this.id(), Number(pair.split('/')[1])),
    () => (this.candidate()?.status === 'SHADOW' ? 15_000 : undefined),
  );
  protected readonly compared = computed(() => {
    const [view, rule] = [this.comparison.value(), this.rule()];
    if (!view || !rule) return undefined;
    const points = (version: number | null) => rule.versions.find((one) => one.version === version)?.points;
    return ofShadow(view, points(view.live), points(view.candidate));
  });

  protected readonly name = computed(() => ruleName(this.id()));
  protected readonly head = computed(() => {
    const rule = this.rule();
    if (!rule) return '';
    if (this.add() !== undefined) return `${VersionForm.title(rule)}.`;
    const [compared, candidate] = [this.compared(), this.candidate()];
    if (candidate && candidate.status !== 'SHADOW') return this.over(rule);
    if (candidate) {
      const version = `Version ${String(candidate.version)}`;
      if (!compared) return `${version} next to the live one.`;
      if (compared.payments === 0) return `${version} has not seen a payment yet.`;
      const all = changed(compared);
      return all === 0
        ? `${version} would have changed nothing.`
        : `${version} would have changed ${many(all, 'outcome')}.`;
    }
    return rule.liveVersion === null
      ? `${this.name()} is not live.`
      : `Version ${String(rule.liveVersion)} decides ${small(this.name())}.`;
  });

  /** The run in shadow has ended, so what counts is what decides now. */
  private over(rule: RuleView): string {
    if (rule.liveVersion === null) return `${this.name()} is not live.`;
    const times = rule.versions.find((one) => one.version === rule.liveVersion)?.periods.length ?? 1;
    const now = rule.liveVersion === this.candidate()?.version && times === 1 ? 'now ' : '';
    return `Version ${String(rule.liveVersion)} ${now}decides ${small(this.name())}${times > 1 ? ' again' : ''}.`;
  }

  protected readonly intro = computed(() => {
    const [rule, compared, candidate] = [this.rule(), this.compared(), this.candidate()];
    if (!rule) return '';
    if (this.add() !== undefined) {
      return 'It decides nothing until somebody activates it. A version never changes, so whoever wants another number makes another version.';
    }
    if (candidate) {
      const last = candidate.shadowPeriods.at(-1);
      const version = `v${String(candidate.version)}`;
      const time = last ? `, ${period(last)}` : '';
      if (candidate.status !== 'SHADOW') {
        const result = compared
          ? ` It covered ${count(compared.payments)} payments, and ${version} would have changed ${many(changed(compared), 'outcome')}. The figures below no longer change.`
          : '';
        return `The shadow run of ${version}${compared ? ` next to ${compared.live}` : ''} is over${time}.${result}`;
      }
      const next = compared ? ` next to ${compared.live} on ${count(compared.payments)} payments` : '';
      return `${this.name()} ${version} runs in shadow${next}${time}. It changes nothing for real.`;
    }
    const one = rule.versions.find((version) => version.version === rule.liveVersion);
    const matches = one ? `Limit: ${small(summary(rule.kind, one.parameters))}. ` : '';
    return rule.kind === 'SHARED_DEVICE'
      ? `${matches}It is asked after the decision, because it needs the payments of other customers. What it finds becomes a case and adds nothing to a score, so it cannot be compared in shadow.`
      : `${matches}No version ran in shadow yet, so there is nothing to compare. Put one in shadow to see what it would change, without deciding anything.`;
  });

  protected readonly asked = signal<Asked | undefined>(undefined);
  /** The numbers of the shadow run may arrive after somebody has asked. */
  protected readonly question = computed((): Question | undefined => {
    const asked = this.asked();
    if (!asked) return undefined;
    const waiting = this.candidate() !== undefined && !this.compared() && !this.comparison.trouble();
    return question(asked.change, asked.rule, asked.version, waiting ? 'waiting' : this.compared());
  });
  protected readonly busy = signal(false);
  protected readonly news = signal<News | undefined>(undefined);

  protected readonly state = computed(() => {
    const [rule, ruleset] = [this.rule(), this.both.value()?.ruleset];
    if (!rule) return { head: '', text: '' };
    if (rule.liveVersion === null) {
      return { head: 'No version is live', text: 'The rule is not asked about any payment.' };
    }
    const shadow = rule.shadowVersion;
    const text =
      rule.kind === 'SHARED_DEVICE'
        ? 'It is asked about every payment after the decision.'
        : `It decides every payment.${shadow === null ? '' : ` v${String(shadow)} runs in shadow and decides nothing.`}`;
    const way = ruleset?.publishedAt === null ? ' The last change is still on its way to the engines.' : '';
    return { head: `v${String(rule.liveVersion)} is live`, text: text + way };
  });

  constructor() {
    // The news of one rule are not those of the next one.
    effect(() => {
      this.id();
      untracked(() => {
        this.news.set(undefined);
      });
    });
    effect(() => {
      const revision = this.both.value()?.ruleset.revision;
      const known = untracked(this.news)?.revision;
      if (known !== undefined && revision !== undefined && revision > known) this.news.set(undefined);
    });
  }

  protected ask({ change, version }: { change: Change; version: number }): void {
    const both = this.both.value();
    if (!both) return;
    this.asked.set({
      change,
      version,
      revision: both.ruleset.revision,
      rule: both.rule,
    });
  }

  protected keep(): void {
    this.asked.set(undefined);
  }

  protected async change(): Promise<void> {
    const asked = this.asked();
    if (!asked || this.busy()) return;
    this.busy.set(true);
    const { change, version, revision } = asked;
    const id = this.id();
    try {
      const rule = await this.send(change, id, version, revision);
      const ruleset = await this.api.ruleset();
      this.both.set({ rule, ruleset });
      this.news.set({ ...done(change, rule, version), revision: ruleset.revision });
    } catch (error) {
      this.news.set(await this.failed(asked, Failure.of(error)));
    } finally {
      this.busy.set(false);
      this.asked.set(undefined);
      afterNextRender(() => this.note()?.focus(), { injector: this.injector });
    }
  }

  private send(change: Change, id: string, version: number, revision: number): Promise<RuleView> {
    switch (change) {
      case 'activate':
        return this.api.activate(id, version, revision);
      case 'roll-back':
        return this.api.rollBack(id, revision);
      case 'shadow':
        return this.api.shadow(id, version, revision);
      case 'end-shadow':
        return this.api.endShadow(id, revision);
      case 'retire':
        return this.api.retire(id, revision);
    }
  }

  private async failed({ change, version }: Asked, failure: Failure): Promise<News> {
    // What is on the screen may be wrong now, whatever the reason was.
    await this.both.refresh();
    const now = this.rule()?.liveVersion;
    const still = now === undefined || now === null ? 'No version is live.' : `v${String(now)} is live.`;
    const advice = failure.conflict ? 'What you see now is up to date.' : 'Try again.';
    return {
      kind: 'bad',
      head: FAILED[change].replace('{v}', `v${String(version)}`),
      text: `${failure.message} ${still} ${advice}`,
      ...(this.both.value() ? { revision: this.both.value()?.ruleset.revision ?? 0 } : {}),
    };
  }

  protected async saved(rule: RuleView): Promise<void> {
    const version = Math.max(...rule.versions.map((one) => one.version));
    const ruleset = this.both.value()?.ruleset;
    if (ruleset) this.both.set({ rule, ruleset });
    await this.router.navigate(['/rules', rule.id]);
    this.news.set({
      kind: 'ok',
      head: `v${String(version)} is a draft`,
      text:
        rule.kind === 'SHARED_DEVICE'
          ? 'It decides nothing until somebody activates it.'
          : 'It decides nothing yet. In shadow it shows first what it would change.',
    });
    afterNextRender(() => this.note()?.focus(), { injector: this.injector });
  }

  protected cancelled(): void {
    void this.router.navigate(['/rules', this.id()]);
  }
}

const FAILED: Record<Change, string> = {
  activate: '{v} was not activated',
  'roll-back': 'It was not rolled back to {v}',
  shadow: '{v} was not put in shadow',
  'end-shadow': 'The shadow run was not ended',
  retire: 'The rule was not taken out',
};

function done(change: Change, rule: RuleView, version: number): News {
  const name = `v${String(version)}`;
  const since = rule.versions.find((one) => one.version === rule.liveVersion)?.periods.at(-1)?.from;
  const shadow = rule.shadowVersion === null ? '' : ` v${String(rule.shadowVersion)} still runs in shadow.`;
  switch (change) {
    case 'activate':
    case 'roll-back':
      return {
        kind: 'ok',
        head: `${name} is live${since === undefined ? '' : ` since ${clock(since)}`}`,
        text: `It decides every payment processed from now on.${shadow}`,
      };
    case 'shadow':
      return {
        kind: 'ok',
        head: `${name} runs in shadow`,
        text: 'It decides nothing. The comparison begins with the next payment.',
      };
    case 'end-shadow':
      return {
        kind: 'ok',
        head: `The shadow run of ${name} is over`,
        text: 'What was counted stays here and does not change any more.',
      };
    case 'retire':
      return {
        kind: 'ok',
        head: 'The rule is out',
        text: 'It is not asked about payments any more. Activate a version to bring it back.',
      };
  }
}
