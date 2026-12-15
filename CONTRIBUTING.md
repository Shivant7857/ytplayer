# Contributing to `ytplayer`

Welcome! This project is currently in **Beta** (`origin/main`). Anyone collaborating on this repository should follow the workflow below so the codebase stays synced and stable.

## Collaboration Workflow

1. **Check GitHub Before Starting**
   - Always run `git fetch origin` and check `origin/main` for new updates before making changes.
   - If updates exist on GitHub, pull/rebase them into your local workspace first.

2. **Fix, Build & Verify**
   - After implementing a feature or fixing a bug, run tests/builds (`./gradlew testDebugUnitTest`, `./gradlew assembleDebug`) and verify that the bug is actually resolved.

3. **Mention New Updates Clearly**
   - Include a clear description of the fix or feature in your commit message, noting the current beta update (see `versionName` in `app/build.gradle.kts`).

4. **Push Only After Verification**
   - Keep commits clean (exclude APKs, `build/`, `.gradle/`, and `local.properties`) and push verified changes to `origin/main`.

For AI coding assistants, see [AGENTS.md](./AGENTS.md) and [.agents/skills/github-collab-workflow/SKILL.md](./.agents/skills/github-collab-workflow/SKILL.md).
