---
name: github-collab-workflow
description: >-
  Mandatory GitHub sync, verification, beta update tracking, and push workflow
  for collaborating on the ytplayer repository. Activate before starting any new
  feature, update, or bug fix, and before committing or pushing changes.
---

# GitHub Collaboration Workflow (`ytplayer`)

Follow these four phases in order whenever working on a new update, feature, or bug fix in this repository.

## Phase 1: Check GitHub & Sync Local Code First
1. Check current branch, remote tracking, and fetch latest updates from `origin`:
   ```bash
   git fetch origin
   git branch -vv
   git status -sb
   ```
2. Compare local `HEAD` with `origin/main`:
   ```bash
   git log --oneline HEAD..origin/main
   ```
3. If `origin/main` has new commits, update local code before starting work:
   ```bash
   git pull --rebase origin main
   ```
   (If you are on a feature branch, rebase or merge `origin/main` into your branch.)

## Phase 2: Implement & Verify the Fix/Update
1. Make the required code changes cleanly and keep edits scoped to the task.
2. Verify the fix or feature directly after your final edit:
   - Run relevant unit tests / checks, e.g.:
     ```bash
     ./gradlew testDebugUnitTest
     ```
   - Build the debug APK if UI/runtime changes were made:
     ```bash
     ./gradlew assembleDebug
     ```
   - Confirm the specific bug no longer reproduces or the new behavior works as expected.
3. Never skip verification or report a fix as complete without running a check after the final edit.

## Phase 3: Document the Update & Beta Mention
1. Check the current beta `versionName` in `app/build.gradle.kts`.
2. Review everything you are about to commit:
   ```bash
   git status
   git diff --stat
   ```
   Make sure no `.apk` files, `.gradle/`, `build/`, or `local.properties` files are included.
3. Write a clear commit message that mentions the beta update and summarizes the fix/change, e.g.:
   ```text
   fix(player): resolve <issue> (beta update)

   - What changed: <concise summary>
   - Verified with: <test/build command or check performed>
   ```

## Phase 4: Push to GitHub & Confirm
1. Re-check `git fetch origin` in case someone pushed while you were working; rebase if needed and re-verify.
2. Push to GitHub:
   ```bash
   git push origin main
   ```
3. Confirm the remote updated cleanly:
   ```bash
   git status -sb
   ```
