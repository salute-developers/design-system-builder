---
name: dsbuilder-task-workflow
description: Manage DS Builder tasks through Git worktrees, OpenSpec, implementation, independent review, verification, archive, and human follow-up.
---

Read and follow these repository-owned sources:

1. `.agents/workflows/dsbuilder-development.md` for the complete process;
2. `.agents/skills/dsbuilder-task-workflow/SKILL.md` for repository routing,
   protected paths and publication boundaries;
3. applicable `AGENTS.md` files for code rules.

When the canonical workflow delegates an OpenSpec phase to an `OPSX` skill,
read and follow the matching repository command:

- Explore: `.claude/commands/opsx/explore.md`;
- Propose: `.claude/commands/opsx/propose.md`;
- Apply: `.claude/commands/opsx/apply.md`;
- Archive: `.claude/commands/opsx/archive.md`.

This mapping applies both to explicit `/opsx:*` commands and to natural-language
requests handled through this skill. Do not reproduce the command procedure from
memory. After Apply, return to the shared workflow for verification and review;
run Archive only after its gates pass.

Use Claude Code's native fresh subagent for the read-only reviewer stage. Keep
implementation and developer interaction in the main conversation. Use
`tools/task` only for `create`, `list`, and `cleanup`; use `tools/verify` for
FAST, policy and audit gates; FULL is available only as an explicit opt-in. Continue interrupted work from the current
diff, OpenSpec artifacts and optional local task state.

FAST starts with Strictacode compare for all selected contours, then runs static
checks and fast unit tests. JVM IntegrationTest categories, native/KMP Node,
installer and package smoke tests belong to FULL. FULL repeats the preflight
before its self-contained complete test/build tasks. Use the canonical workflow
for category names and Gradle entrypoints; never move analyzer fixes after review.

The mandatory local gate is FAST including Strictacode. FULL is an explicit
opt-in command, not a task-workflow stage.
