import type { components } from './schema';

type Schemas = components['schemas'];

export type Me = Schemas['Me'];
export type Role = Me['role'];
export type CaseItem = Schemas['CaseItem'];
export type CasesView = Schemas['CasesView'];
export type CaseView = Schemas['CaseView'];
export type AlertView = Schemas['AlertView'];
export type Verdict = NonNullable<CaseView['verdict']>;
export type DecisionView = Schemas['DecisionView'];
export type ResultView = Schemas['ResultView'];
export type ShadowView = Schemas['ShadowView'];
export type RulesetView = Schemas['RulesetView'];
export type RevisionView = Schemas['RevisionView'];
export type RuleView = Schemas['RuleView'];
/** A rule with a new version, and which one that is. */
export type AddedView = Schemas['AddedView'];
export type VersionView = Schemas['VersionView'];
export type Kind = RuleView['kind'];
export type Parameters = VersionView['parameters'];
export type ComparisonView = Schemas['ComparisonView'];
export type ExampleView = Schemas['ExampleView'];
export type ReplayRow = Schemas['ReplayRow'];
export type ReplayReport = Schemas['ReplayReport'];
export type ReplayRequest = Schemas['ReplayRequest'];
export type Problem = Schemas['Problem'];

/** Which cases to list. */
export type Show = 'OPEN' | 'MARKED' | 'ALL';

/** The API document has the outcomes as plain text. */
export type Outcome = 'APPROVE' | 'REVIEW' | 'DECLINE';
