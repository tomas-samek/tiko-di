---
name: tiko-retrospective
description: Use after a tiko-di release has shipped (the last step of tiko-release), or when the owner asks to look back at a release cycle. Reviews the cycle from the previous release tag to the new one — fix-up PRs, CI reruns and failures, failed release attempts, gate findings, the owner's corrections — and proposes changes to skills, registries, house rules, tests and guards. The owner picks; each picked item becomes an investigation issue in the next milestone.
---

# tiko-retrospective

The release gates look at what a release **ships**: `tiko-architect` at the architecture,
`tiko-security` at the security model, `tiko-release` at the release mechanics. This skill looks at
what the cycle **cost**: the work that had to be done twice, the failures that came back, the
corrections the owner had to make. It turns the costs that repeat into changes, so the next cycle
does not pay them again.

Examples it is meant to catch (from the 0.8.0 cycle): Tiko's cold start grew 12 ms over seven
releases before anyone looked (#885, then the gate #887); `main` went red after two parallel PRs
that changed a skill and its bundled copy were merged 21 s apart (#863, #864 → #868); CI jobs failed
on Maven Central `429` and were rerun by hand for days until the Maven cache was found to be saved
by the wrong job (#878, #884).

## The rule — propose, don't apply

> **The retrospective edits nothing.** It reports what the cycle cost, with evidence, and proposes
> one change for each item. The owner picks. Each picked item becomes an investigation issue in
> the next milestone, and is worked like any other issue.

Why it is load-bearing: a finding is the retrospective's guess at a cause. Applied straight away,
a wrong guess turns into a rule nobody questions. Filed as an issue, it gets the issue-fix
playbook's cold reproduction first.

Two more rules hold everywhere in this skill:

- **Nothing about an undisclosed vulnerability** goes into the report, an issue or a commit before
  its advisory is published (`tiko-security`'s load-bearing rule). Leave such an item out of the
  written report and mention it to the owner in private.
- The owner's corrections come from the agent's memory, which is private: quote what they were
  about, never who said what or personal details.

## Step 1 — the cycle

```bash
PREV=v<prev>; NEW=v<new>                       # e.g. v0.7.0, v0.8.0
SINCE=$(git log -1 --format=%cs "$PREV"); UNTIL=$(git log -1 --format=%cs "$NEW")   # dates: gh search takes no times
git log "$PREV..$NEW" --oneline | wc -l
```

Read the previous retrospective, `docs/retrospectives/$PREV.md`, if there is one. Its picked
issues are the first thing to check: did each land, and did the cost it was about come back?

## Step 2 — read the sources

Read each source for the window `SINCE..UNTIL`. Collect items, each with the evidence a reader can
open (a PR, an issue, a run, a commit).

| Source | How | What to look for |
|---|---|---|
| Merged PRs | `gh pr list --state merged --search "merged:$SINCE..$UNTIL" --limit 300 --json number,title,mergedAt,files` | a `fix`, `ci` or `test` PR touching what another PR merged days before; two PRs merged close together that touched the same derived files; a revert |
| `main` CI | `gh run list --branch main --created "$SINCE..$UNTIL" --limit 1000 --json databaseId,workflowName,conclusion,headSha` | every failed run on `main`: which commit broke it, which fixed it, how long it stayed red |
| PR CI reruns | `gh run list --created "$SINCE..$UNTIL" --limit 1000 --json databaseId,attempt,conclusion,headBranch`, then the failed step of each run with `attempt > 1` (`gh run view <id> --log-failed`) | the same failure reason more than once (a flaky test, a rate limit, a timeout) |
| Release attempts | `gh run list --workflow release.yml --created ">$SINCE" --json createdAt,conclusion,databaseId` | failed attempts, and the step that failed |
| Issues | `gh issue list --state all --search "created:$SINCE..$UNTIL" --limit 300 --json number,title,milestone,state,closedAt` | issues the gates filed; issues reopened; issues moved out of the milestone; issues open for most of the cycle |
| Gate reports | the `tiko-architect` and `tiko-security` reports of this release (in the release conversation, PR comments or the release's memory note); `git diff $PREV..$NEW -- docs/architecture-invariants.md docs/security-model.md` | a finding of the same kind as in the previous release; a registry entry that changed because something slipped through |
| House rules | `git log $PREV..$NEW --oneline -- CLAUDE.md .claude/rules .ai-skills .claude/commands` | a rule added in reaction to a failure: check it now covers the next case too |
| The owner's corrections | the agent's memory, `feedback_*` notes created or changed in the window | a correction given more than once, or one no rule or test enforces yet |

Group the items: one item per cost, with all its evidence, not one per PR. Drop what happened once
and is already prevented by a test or a rule added in the cycle — list those under "Already
handled" with the guard that handles them.

## Step 3 — the report

For each item, one proposed change that names the file it would change: a skill
(`.ai-skills/*/SKILL.md`), a registry entry (`docs/architecture-invariants.md`,
`docs/security-model.md`), a house rule (`CLAUDE.md`, `.claude/rules/*.md`), a test or guard, or a
workflow. A proposal that needs a design decision says so instead of deciding it.

```
## Retrospective vPREV..vNEW

Cycle: <SINCE> – <UNTIL>; <n> commits, <n> PRs, <n> issues; <n> failed runs on main, <n> PR reruns,
<n> release attempts.

Last retrospective's picks: #a landed, cost gone; #b landed, came back as item 2; …

| # | What recurred or cost time | Evidence | Proposed change |
|---|---|---|---|
| 1 | <the cost, one line> | #PR, #issue, run <id> | <what changes, in which file> |

Already handled: <item> — <the test or rule from this cycle that prevents it>.
```

Present it to the owner and ask which items to file. Do not file before the owner picks.

## Step 4 — file the picked items

The picked items go to the next release's milestone. If it does not exist yet, ask the owner for
its title and due date (every open milestone carries one) before creating it.

Each issue follows "Issue Writing" in `CLAUDE.md`: scope with the symptoms and their evidence,
files, acceptance as the user-visible outcome, out of scope. **The proposed change stays in the
report, not in the issue body**: the issue states what happened, and links the report as its
rationale. Several picked items of the same kind go into one issue as a checklist.

Then write the report, with the filed issue numbers in place of the proposals the owner did not
pick, to `docs/retrospectives/$NEW.md`, and open a docs PR with it. The next retrospective starts
from it.

## What this skill does NOT do

- Change a skill, a rule, a registry, a test or a workflow. The issues it files do that, later.
- File anything the owner did not pick.
- Review code (`code-review`) or re-run the release gates.
