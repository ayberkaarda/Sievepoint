import { HttpClient } from '@angular/common/http';
import { inject, Service } from '@angular/core';
import { firstValueFrom, timeout, type Observable } from 'rxjs';
import { Failure } from './failure';
import type {
  AddedView,
  CasesView,
  CaseView,
  ComparisonView,
  DecisionView,
  Me,
  Parameters,
  ReplayRequest,
  ReplayRow,
  RevisionView,
  RulesetView,
  RuleView,
  Show,
  Verdict,
} from './types';

const PATIENCE = 20_000;

/** The calls of docs/openapi.json that the console needs. Every one fails with a {@link Failure}. */
@Service()
export class Api {
  private readonly http = inject(HttpClient);

  me(): Promise<Me> {
    return this.get('/me');
  }

  cases(show: Show, after?: string): Promise<CasesView> {
    return this.get('/cases', { state: show, ...(after === undefined ? {} : { after }) });
  }

  case(id: string): Promise<CaseView> {
    return this.get(`/cases/${encodeURIComponent(id)}`);
  }

  /** @param version the one that was seen */
  mark(id: string, verdict: Verdict, version: number): Promise<CaseView> {
    return this.post(`/cases/${encodeURIComponent(id)}/mark`, { verdict, version });
  }

  undo(id: string, version: number): Promise<CaseView> {
    return this.post(`/cases/${encodeURIComponent(id)}/undo`, { version });
  }

  decision(id: string): Promise<DecisionView> {
    return this.get(`/decisions/${encodeURIComponent(id)}`);
  }

  async decisionsOf(customer: string): Promise<DecisionView[]> {
    return (await this.get<{ items: DecisionView[] }>('/decisions', { customer })).items;
  }

  ruleset(): Promise<RulesetView> {
    return this.get('/ruleset');
  }

  /** @param before only older ones */
  async revisions(before?: number): Promise<RevisionView[]> {
    const parameters = before === undefined ? {} : { before: String(before) };
    return (await this.get<{ items: RevisionView[] }>('/ruleset/revisions', parameters)).items;
  }

  limits(review: number, decline: number, revision: number): Promise<RulesetView> {
    return this.ask(this.http.put<RulesetView>('/v1/ruleset/limits', { review, decline, revision }));
  }

  async rules(): Promise<RuleView[]> {
    return (await this.get<{ items: RuleView[] }>('/rules')).items;
  }

  rule(id: string): Promise<RuleView> {
    return this.get(`/rules/${encodeURIComponent(id)}`);
  }

  /** @param live the version that it ran beside, or 0 if the rule was not live. Without it: the last one */
  comparison(id: string, version: number, live?: number): Promise<ComparisonView> {
    return this.get(
      `/rules/${encodeURIComponent(id)}/versions/${String(version)}/comparison`,
      live === undefined ? {} : { live: String(live) },
    );
  }

  addVersion(id: string, points: number, parameters: Parameters, note: string): Promise<AddedView> {
    return this.post(`/rules/${encodeURIComponent(id)}/versions`, { points, parameters, note });
  }

  activate(id: string, version: number, revision: number): Promise<RuleView> {
    return this.post(`/rules/${encodeURIComponent(id)}/versions/${String(version)}/activate`, { revision });
  }

  shadow(id: string, version: number, revision: number): Promise<RuleView> {
    return this.post(`/rules/${encodeURIComponent(id)}/versions/${String(version)}/shadow`, { revision });
  }

  endShadow(id: string, revision: number): Promise<RuleView> {
    return this.post(`/rules/${encodeURIComponent(id)}/end-shadow`, { revision });
  }

  rollBack(id: string, revision: number): Promise<RuleView> {
    return this.post(`/rules/${encodeURIComponent(id)}/roll-back`, { revision });
  }

  retire(id: string, revision: number): Promise<RuleView> {
    return this.post(`/rules/${encodeURIComponent(id)}/retire`, { revision });
  }

  async replays(): Promise<ReplayRow[]> {
    return (await this.get<{ items: ReplayRow[] }>('/replays')).items;
  }

  replay(id: number): Promise<ReplayRow> {
    return this.get(`/replays/${String(id)}`);
  }

  startReplay(request: ReplayRequest): Promise<ReplayRow> {
    return this.post('/replays', request);
  }

  private get<T>(path: string, params: Record<string, string> = {}): Promise<T> {
    return this.ask(this.http.get<T>(`/v1${path}`, { params }));
  }

  private post<T>(path: string, body: unknown): Promise<T> {
    return this.ask(this.http.post<T>(`/v1${path}`, body));
  }

  private async ask<T>(answer: Observable<T>): Promise<T> {
    try {
      return await firstValueFrom(answer.pipe(timeout(PATIENCE)));
    } catch (error) {
      throw Failure.of(error);
    }
  }
}
