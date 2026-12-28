import type { RuleView, VersionView } from '../api/types';
import { effect, type Compared } from '../words/comparison';
import { lines } from '../words/rules';
import { ruleName, small } from '../words/text';
import { sideBySide, type Question } from './confirm';
import type { Change } from './version-list';

const ARRIVED = 'as soon as the change has reached the engines';

/** The versions whose shadow run can say something about a change, the one that was in shadow first. */
export function pairs(change: Change, rule: RuleView, version: number): [number, number | null][] {
  if (change !== 'activate' && change !== 'roll-back') return [];
  const live = rule.liveVersion;
  const ran = (number: number) =>
    rule.versions.some((one) => one.version === number && one.shadowPeriods.length > 0);
  const both: [number, number | null][] =
    live === null
      ? [[version, null]]
      : [
          [version, live],
          [live, version],
        ];
  return both.filter(([candidate]) => ran(candidate));
}

/** What to ask before a change, with the version that is live next to the one that is meant. */
export function question(
  change: Change,
  rule: RuleView,
  version: number,
  compared: Compared | 'waiting' | 'unknown' | undefined,
): Question {
  const name = small(ruleName(rule.id));
  const meant = `v${String(version)}`;
  const live = rule.liveVersion === null ? undefined : `v${String(rule.liveVersion)}`;
  const of = (one: number | null): VersionView | undefined => rule.versions.find((v) => v.version === one);
  const linesOf = (one: VersionView | undefined) => (one ? lines(rule.kind, one.points, one.parameters) : []);
  const shared = {
    subject: 'Matches when',
    now: live ? `${live}, live now` : 'Nothing live',
    then: meant,
    lines: sideBySide(linesOf(of(rule.liveVersion)), linesOf(of(version))),
    back: false,
  };
  const decides = `${meant} decides every payment ${ARRIVED}${live ? `, in place of ${live}` : ''}. Decisions already made keep the version they used.`;
  // The numbers of a shadow run are about one pair of versions only.
  const counted =
    typeof compared === 'object' &&
    [`v${String(compared.candidate)}`, compared.live].sort().join() ===
      [meant, live ?? 'no version'].sort().join()
      ? compared
      : undefined;
  const nobody =
    compared === 'waiting'
      ? 'Looking for what the shadow run has counted.'
      : compared === 'unknown'
        ? 'What the shadow run has counted could not be loaded.'
        : live
          ? `${meant} was not run in shadow next to ${live}, so nobody has counted how many outcomes would change.`
          : 'Nobody has counted how many outcomes would change.';

  switch (change) {
    case 'activate':
      return {
        ...shared,
        title: `Activate ${name} ${meant}?`,
        text: decides,
        effect: counted ? effect(counted, counted.candidate !== version) : nobody,
        keep: live ? `Keep ${live}` : 'Cancel',
        yes: `Activate ${meant}`,
        doing: `Activating ${meant}`,
      };
    case 'roll-back':
      return {
        ...shared,
        title: `Roll back ${name} to ${meant}?`,
        text: decides,
        effect: counted ? effect(counted, counted.candidate !== version) : nobody,
        keep: `Keep ${live ?? 'it'}`,
        yes: `Roll back to ${meant}`,
        doing: `Rolling back to ${meant}`,
        back: true,
      };
    case 'shadow':
      return {
        ...shared,
        title: `Put ${name} ${meant} in shadow?`,
        text: `${meant} is asked about every payment ${ARRIVED}, and decides nothing. ${live ? `${live} stays live.` : ''}`,
        effect:
          rule.shadowVersion === null
            ? 'As soon as payments come in, this page compares both.'
            : `It takes the place of v${String(rule.shadowVersion)}, whose comparison ends and stays here.`,
        keep: 'Cancel',
        yes: `Put ${meant} in shadow`,
        doing: `Putting ${meant} in shadow`,
      };
    case 'end-shadow':
      return {
        ...shared,
        title: `End the shadow run of ${name} ${meant}?`,
        text: `The engines stop asking ${meant}. ${live ? `${live} stays live, so no outcome changes.` : 'No outcome changes.'}`,
        effect: 'What was counted so far stays here.',
        keep: `Keep it in shadow`,
        yes: 'End the shadow run',
        doing: 'Ending the shadow run',
      };
    case 'retire': {
      const now = linesOf(of(rule.liveVersion));
      return {
        ...shared,
        title: `Take ${name} out of the live rules?`,
        text: `${meant} stops deciding, and nothing takes its place. Its versions stay, and any of them can be activated again.${rule.shadowVersion === null ? '' : ` v${String(rule.shadowVersion)} still runs in shadow and decides nothing.`}`,
        then: 'Without the rule',
        lines: now.map((line) => ({ ...line, then: line.label === 'Points' ? '0' : 'not asked' })),
        effect: `Nobody has counted how many outcomes would change. It cannot be rolled back, only activated.`,
        keep: `Keep ${meant}`,
        yes: 'Take it out',
        doing: 'Taking it out',
      };
    }
  }
}
