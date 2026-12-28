import { computed, inject, type Signal } from '@angular/core';
import { Api } from '../api/api';
import type { DecisionView, RuleView } from '../api/types';
import { live, type Live } from '../app/live';
import type { Limits } from '../words/score';

export interface Explained {
  decision: DecisionView;
  limits: Limits;
  rules: RuleView[];
}

/** A decision with what is needed to explain it: the limits that it was made with, and the rules in words. */
export function explained(id: () => string | undefined): Live<Explained> & { ready: Signal<boolean> } {
  const api = inject(Api);
  const loaded = live(id, async (transaction): Promise<Explained> => {
    const [decision, rules, ruleset] = await Promise.all([
      api.decision(transaction),
      api.rules(),
      api.ruleset(),
    ]);
    if (ruleset.revision === decision.revision) return { decision, rules, limits: ruleset };
    // Somebody may have changed the limits since then.
    const [then] = await api.revisions(decision.revision + 1);
    return { decision, rules, limits: then?.revision === decision.revision ? then : ruleset };
  });
  return { ...loaded, ready: computed(() => loaded.value() !== undefined) };
}
