import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api } from '../api/api';
import type { RevisionView, RulesetView, RuleView } from '../api/types';
import { live, type Live } from '../app/live';
import { Session } from '../app/session';
import { Who } from '../app/who';
import { Button } from '../ui/button';
import { Freshness } from '../ui/freshness';
import { Loading } from '../ui/loading';
import { Note } from '../ui/note';
import { many } from '../words/number';
import { summary } from '../words/rules';
import { bands } from '../words/score';
import { list, ruleName } from '../words/text';
import { moment } from '../words/time';
import { LimitsDialog } from './limits-dialog';

const NEWEST = 8;

interface Rules {
  rules: RuleView[];
  ruleset: RulesetView;
  revisions: RevisionView[];
}

/** All rules with the version that is live, the two limits, and who changed what. */
@Component({
  selector: 'sp-rules-page',
  imports: [Button, Freshness, LimitsDialog, Loading, Note, RouterLink, Who],
  template: `
    <main id="main" class="page" tabindex="-1">
      @if (all.value()) {
        <h1 class="lead">{{ head() }}</h1>
        <p class="intro">{{ intro() }}</p>
        <ol class="reasons rules">
          @for (rule of rules(); track rule.id) {
            <li [class.out]="!rule.live">
              @if (rule.after) {
                <span class="after">After the decision</span>
              } @else {
                <span class="points">{{ rule.points }}</span>
              }
              <div>
                <p class="say">
                  <a [routerLink]="['/rules', rule.id]">{{ rule.name }}</a>
                </p>
                <p class="what">{{ rule.what }}</p>
                <p class="source">{{ rule.state }}</p>
              </div>
            </li>
          }
        </ol>
      } @else {
        <sp-loading what="The rules" [trouble]="all.trouble()" (again)="all.refresh()" />
      }
    </main>
    <section class="panel" aria-label="Limits and changes">
      <div class="panel-head">
        <h2>Limits</h2>
        <sp-freshness [trouble]="all.trouble()" />
      </div>
      @if (all.value(); as it) {
        @if (changed()) {
          <sp-note kind="ok" head="The limits are changed"
            >They count for every payment as soon as the change has reached the engines.</sp-note
          >
        }
        <dl class="limits">
          @for (band of scale(); track band.name) {
            <div>
              <dt>{{ band.name }}</dt>
              <dd>{{ band.range }}</dd>
            </div>
          }
        </dl>
        @if (session.admin()) {
          <p class="new">
            <button spButton="calm" type="button" (click)="changing.set(true)">Change the limits</button>
          </p>
        }
        <h2 class="second-head">Latest changes</h2>
        <ol class="changes-list">
          @for (one of changes(); track one.revision) {
            <li>
              <p>
                @if (one.rule) {
                  <a [routerLink]="['/rules', one.rule]">{{ one.name }}</a>
                }
                {{ one.what }}
              </p>
              <p class="when">{{ one.by }}, {{ one.at }}</p>
            </li>
          }
        </ol>
      }
      <sp-who />
    </section>
    @if (changing() && all.value(); as it) {
      <sp-limits-dialog
        [ruleset]="it.ruleset"
        (saved)="saved($event)"
        (outdated)="all.refresh()"
        (closed)="changing.set(false)"
      />
    }
  `,
})
export class RulesPage {
  private readonly api = inject(Api);
  protected readonly session = inject(Session);

  protected readonly all: Live<Rules> = live(
    () => 'all',
    async () => {
      const [ruleset, rules, revisions] = await Promise.all([
        this.api.ruleset(),
        this.api.rules(),
        this.api.revisions(),
      ]);
      return { ruleset, rules, revisions };
    },
    () => 10_000,
  );
  protected readonly changing = signal(false);
  protected readonly changed = signal(false);

  protected readonly rules = computed(() =>
    (this.all.value()?.rules ?? [])
      .map((rule) => {
        const one = rule.versions.find((version) => version.version === rule.liveVersion);
        const shadow = rule.shadowVersion === null ? '' : ` v${String(rule.shadowVersion)} runs in shadow.`;
        const since = one?.periods.at(-1)?.from;
        return {
          id: rule.id,
          name: ruleName(rule.id),
          live: one !== undefined,
          after: rule.kind === 'SHARED_DEVICE',
          points: one ? String(one.points) : '0',
          what: one ? `${summary(rule.kind, one.parameters)}.` : 'No version is live.',
          state:
            (one ? `v${String(one.version)} is live${since ? ` since ${moment(since)}` : ''}.` : '') +
            shadow +
            (rule.kind === 'SHARED_DEVICE'
              ? ' It adds nothing to a score. What it finds becomes a case.'
              : ''),
        };
      })
      .sort(
        (a, b) =>
          Number(b.live) - Number(a.live) ||
          Number(a.after) - Number(b.after) ||
          Number(b.points) - Number(a.points),
      ),
  );

  protected readonly head = computed(() => {
    const alive = this.rules().filter((rule) => rule.live).length;
    return alive === 0
      ? 'No rule is live.'
      : `${many(alive, 'rule')} look${alive === 1 ? 's' : ''} at every payment.`;
  });
  protected readonly intro = computed(() => {
    const running = (this.all.value()?.rules ?? [])
      .filter((rule) => rule.shadowVersion !== null)
      .map((rule) => `${ruleName(rule.id).toLowerCase()} v${String(rule.shadowVersion)}`);
    const shadows =
      running.length === 0
        ? 'No version runs in shadow.'
        : `In shadow ${running.length === 1 ? 'is' : 'are'} ${list(running)}, which decide${running.length === 1 ? 's' : ''} nothing.`;
    return `Those that match add their points, and the sum decides. ${shadows}`;
  });
  protected readonly scale = computed(() => {
    const ruleset = this.all.value()?.ruleset;
    return ruleset ? bands(ruleset) : [];
  });

  protected readonly changes = computed(() =>
    (this.all.value()?.revisions ?? []).slice(0, NEWEST).map((one) => ({
      revision: one.revision,
      rule: one.ruleId,
      name: one.ruleId === null ? '' : ruleName(one.ruleId),
      what: WHAT[one.action].replace('{limits}', `${String(one.review)} and ${String(one.decline)}`),
      by: one.createdBy,
      at: moment(one.createdAt),
    })),
  );

  protected saved(ruleset: RulesetView): void {
    const all = this.all.value();
    if (all) this.all.set({ ...all, ruleset });
    this.changing.set(false);
    this.changed.set(true);
    void this.all.refresh();
  }
}

/** The API does not say which version it was. */
const WHAT: Record<RevisionView['action'], string> = {
  BEGIN: 'The first rules, with the limits {limits}',
  ACTIVATE: 'got another live version',
  ROLL_BACK: 'was rolled back',
  RETIRE: 'was taken out',
  LIMITS: 'The limits are {limits}',
  SHADOW: 'got a version in shadow',
  END_SHADOW: 'has no version in shadow any more',
};
