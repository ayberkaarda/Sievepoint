import {
  afterNextRender,
  Component,
  computed,
  DestroyRef,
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
import type { AddedView, ComparisonView, RuleView } from '../api/types';
import { live, type Live } from '../app/live';
import { Session } from '../app/session';
import { Who } from '../app/who';
import { Button } from '../ui/button';
import { Freshness } from '../ui/freshness';
import { Loading } from '../ui/loading';
import { Note } from '../ui/note';
import { changed, ofShadow, type Compared } from '../words/comparison';
import { count, many } from '../words/number';
import { summary } from '../words/rules';
import { ruleName, small } from '../words/text';
import { clock, period } from '../words/time';
import { Comparison } from './comparison';
import { Confirm, type Question } from './confirm';
import { pairs, question } from './questions';
import { VersionForm } from './version-form';
import { VersionList, type Change } from './version-list';

/** The rule is the one that was on the screen. If the rules are others by now, the service refuses the change. */
interface Asked {
  change: Change;
  version: number;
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
  private readonly life = inject(DestroyRef);
  protected readonly session = inject(Session);

  readonly id = input.required<string>();
  /** The version to compare, from the address. Otherwise the one in shadow. */
  readonly compare = input<string>();
  /** The live version that it ran beside, from the address: 0 if the rule was not live. Otherwise the last one. */
  readonly beside = input<string>();
  /** Set if the address ends with /new. */
  readonly add = input<string>();

  private readonly note = viewChild('news', { read: Note });

  /** The rule, and whether the last change of any rule is still on its way to the engines. */
  protected readonly both: Live<{ rule: RuleView; pending: boolean }> = live(
    this.id,
    async (id) => {
      const [ruleset, rule] = await Promise.all([this.api.ruleset(), this.api.rule(id)]);
      return { rule, pending: ruleset.publishedAt === null || ruleset.revision < rule.revision };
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
  /** The live version of the address, if the address is about this candidate. */
  private readonly chosen = computed(() => {
    const beside = this.beside() ?? '';
    return this.candidate()?.version === Number(this.compare()) && /^\d{1,9}$/.test(beside)
      ? Number(beside)
      : undefined;
  });
  /** Whether the two versions that are shown still answer next to each other. */
  protected readonly running = computed(() => {
    const [chosen, live] = [this.chosen(), this.rule()?.liveVersion ?? 0];
    return this.candidate()?.status === 'SHADOW' && (chosen === undefined || chosen === live);
  });
  private readonly pair = computed(() => {
    const [id, candidate, chosen] = [this.id(), this.candidate()?.version, this.chosen()];
    return candidate === undefined ? undefined : `${id}/${String(candidate)}/${String(chosen ?? '')}`;
  });
  protected readonly comparison: Live<ComparisonView> = live(
    this.pair,
    (pair) => {
      const [id = '', candidate, beside = ''] = pair.split('/');
      return this.api.comparison(id, Number(candidate), beside === '' ? undefined : Number(beside));
    },
    // Decisions and labels can arrive after the end.
    () => (this.running() ? 15_000 : 60_000),
  );
  protected readonly compared = computed(() => {
    const [view, rule] = [this.comparison.value(), this.rule()];
    return view && rule ? RulePage.compared(view, rule) : undefined;
  });

  private static compared(view: ComparisonView, rule: RuleView): Compared {
    const points = (version: number | null) => rule.versions.find((one) => one.version === version)?.points;
    return ofShadow(view, points(view.live), points(view.candidate));
  }

  protected readonly name = computed(() => ruleName(this.id()));
  protected readonly head = computed(() => {
    const rule = this.rule();
    if (!rule) return '';
    if (this.add() !== undefined) return `${VersionForm.title(rule)}.`;
    const [compared, candidate] = [this.compared(), this.candidate()];
    if (candidate && !this.running()) return this.over(rule);
    if (candidate) {
      const version = `Version ${String(candidate.version)}`;
      if (!compared)
        return `${version} ${rule.liveVersion === null ? 'runs in shadow' : 'next to the live one'}.`;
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
      // The service does not say when an older pair was asked.
      const time = last && this.chosen() === undefined ? `, ${period(last)}` : '';
      const beside = compared && !compared.alone ? ` next to ${compared.live}` : '';
      if (!this.running()) {
        const result = compared
          ? ` It covered ${count(compared.payments)} payments, and ${version} would have changed ${many(changed(compared), 'outcome')}. The figures can still grow a little, until the last decisions and labels have arrived.`
          : '';
        return `The shadow run of ${version}${beside} is over${time}.${result}`;
      }
      const next = compared ? `${beside} on ${count(compared.payments)} payments` : '';
      return `${this.name()} ${version} runs in shadow${next}${time}. It changes nothing for real.`;
    }
    const one = rule.versions.find((version) => version.version === rule.liveVersion);
    const matches = one ? `Limit: ${small(summary(rule.kind, one.parameters))}. ` : '';
    return rule.kind === 'SHARED_DEVICE'
      ? `${matches}It is asked after the decision, because it needs the payments of other customers. What it finds becomes a case and adds nothing to a score, so it cannot be compared in shadow.`
      : `${matches}No version ran in shadow yet, so there is nothing to compare. Put one in shadow to see what it would change, without deciding anything.`;
  });

  protected readonly asked = signal<Asked | undefined>(undefined);
  private readonly counting = computed(() => {
    const asked = this.asked();
    return asked && pairs(asked.change, asked.rule, asked.version).length > 0 ? asked : undefined;
  });
  /**
   * What a shadow run has counted about the two versions of the question, whichever ones the page compares. Null if they
   * never ran next to each other. It is loaded once, so nothing moves while somebody reads.
   */
  private readonly counted: Live<Compared | null> = live(this.counting, async (asked) => {
    for (const [candidate, beside] of pairs(asked.change, asked.rule, asked.version)) {
      try {
        const view = await this.api.comparison(asked.rule.id, candidate, beside ?? 0);
        return RulePage.compared(view, asked.rule);
      } catch (error) {
        if (Failure.of(error).status !== 404) throw error;
      }
    }
    return null;
  });
  /** The numbers of the shadow run may arrive after somebody has asked. */
  protected readonly question = computed((): Question | undefined => {
    const asked = this.asked();
    if (!asked) return undefined;
    const counted = this.counted.value();
    const open = this.counting() === undefined ? undefined : this.counted.trouble() ? 'unknown' : 'waiting';
    return question(
      asked.change,
      asked.rule,
      asked.version,
      counted === undefined ? open : (counted ?? undefined),
    );
  });
  protected readonly busy = signal(false);
  protected readonly news = signal<News | undefined>(undefined);

  protected readonly state = computed(() => {
    const rule = this.rule();
    if (!rule) return { head: '', text: '' };
    const shadow = rule.shadowVersion;
    const way = this.both.value()?.pending ? ' The last change is still on its way to the engines.' : '';
    if (rule.liveVersion === null) {
      const text =
        shadow === null
          ? 'The rule is not asked about any payment.'
          : `v${String(shadow)} runs in shadow. It is asked about every payment and decides nothing.`;
      return { head: 'No version is live', text: text + way };
    }
    const text =
      rule.kind === 'SHARED_DEVICE'
        ? 'It is asked about every payment after the decision.'
        : `It decides every payment.${shadow === null ? '' : ` v${String(shadow)} runs in shadow and decides nothing.`}`;
    return { head: `v${String(rule.liveVersion)} is live`, text: text + way };
  });

  constructor() {
    // The news of one rule are not those of the next one, and neither is a question.
    effect(() => {
      this.id();
      untracked(() => {
        this.news.set(undefined);
        this.asked.set(undefined);
      });
    });
    effect(() => {
      const revision = this.rule()?.revision;
      const known = untracked(this.news)?.revision;
      if (known !== undefined && revision !== undefined && revision > known) this.news.set(undefined);
    });
  }

  protected ask({ change, version }: { change: Change; version: number }): void {
    const rule = this.rule();
    if (rule) this.asked.set({ change, version, rule });
  }

  protected keep(): void {
    this.asked.set(undefined);
  }

  protected async change(): Promise<void> {
    const asked = this.asked();
    if (!asked || this.busy()) return;
    this.busy.set(true);
    const { change, version } = asked;
    const { id, revision } = asked.rule;
    // Somebody can go to another rule before the answer is there.
    const left = () => this.life.destroyed || this.id() !== id;
    let news: News;
    try {
      const rule = await this.send(change, id, version, revision);
      if (!left()) this.both.set({ rule, pending: true });
      news = { ...done(change, rule, version), revision: rule.revision };
    } catch (error) {
      news = await this.failed(asked, Failure.of(error), left);
    }
    this.busy.set(false);
    if (left()) return;
    this.news.set(news);
    this.asked.set(undefined);
    afterNextRender(() => this.note()?.focus(), { injector: this.injector });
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

  private async failed({ change, version }: Asked, failure: Failure, left: () => boolean): Promise<News> {
    // What is on the screen may be wrong now, whatever the reason was.
    if (!left()) await this.both.refresh();
    const now = this.rule();
    const live = now?.liveVersion ?? null;
    const state = live === null ? 'No version is live.' : `v${String(live)} is live.`;
    const old = this.both.trouble() !== undefined;
    const advice = failure.unanswered
      ? 'Look at the versions before you try again.'
      : failure.conflict
        ? 'What you see now is up to date.'
        : 'Try again.';
    return {
      kind: 'bad',
      head: (failure.unanswered ? UNSURE : FAILED)[change].replace('{v}', `v${String(version)}`),
      text: `${failure.message} ${old ? 'What you see may be old. Reload the page before you try again.' : `${state} ${advice}`}`,
      ...(now ? { revision: now.revision } : {}),
    };
  }

  protected async saved({ version, rule }: AddedView): Promise<void> {
    // A draft is not a change of the rules, so nothing is on its way because of it.
    this.both.set({ rule, pending: this.both.value()?.pending ?? false });
    await this.router.navigate(['/rules', rule.id]);
    if (this.life.destroyed || this.id() !== rule.id) return;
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

/** The answer was lost, and the change may have been made. */
const UNSURE: Record<Change, string> = {
  activate: 'It is not known whether {v} was activated',
  'roll-back': 'It is not known whether it was rolled back to {v}',
  shadow: 'It is not known whether {v} was put in shadow',
  'end-shadow': 'It is not known whether the shadow run was ended',
  retire: 'It is not known whether the rule was taken out',
};

const ARRIVED = 'as soon as the change has reached the engines';

function done(change: Change, rule: RuleView, version: number): News {
  const name = `v${String(version)}`;
  const since = rule.versions.find((one) => one.version === version)?.periods.at(-1)?.from;
  const shadow = rule.shadowVersion === null ? '' : ` v${String(rule.shadowVersion)} still runs in shadow.`;
  switch (change) {
    case 'activate':
    case 'roll-back':
      return {
        kind: 'ok',
        head: `${name} is live${since === undefined ? '' : ` since ${clock(since)}`}`,
        text: `It decides every payment ${ARRIVED}.${shadow}`,
      };
    case 'shadow':
      return {
        kind: 'ok',
        head: `${name} runs in shadow`,
        text: `It decides nothing. The comparison begins ${ARRIVED}.`,
      };
    case 'end-shadow':
      return {
        kind: 'ok',
        head: `The shadow run of ${name} is over`,
        text: 'What was counted stays here. It can still grow a little, until the last decisions and labels have arrived.',
      };
    case 'retire':
      return {
        kind: 'ok',
        head: 'The rule is out',
        text: `It decides nothing any more ${ARRIVED}. Activate a version to bring it back.`,
      };
  }
}
