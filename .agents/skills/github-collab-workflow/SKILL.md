---
name: github-collab-workflow
description: >-
  Mandatory GitHub sync, verification, beta update tracking, and push workflow
  for collaborating on the ytplayer repository. Activate before starting any new
  feature, update, or bug fix, and before committing or pushing changes.
---

# GitHub Collaboration Workflow (`ytplayer`)

Follow these four phases in order whenever working on a new update, feature, or bug fix in this repository.

## Phase 1: Fast GitHub Check & Incremental Sync (No Full-Repo Scan)
1. Compare the remote `origin/main` commit hash/timestamp with local `HEAD` without scanning or downloading the whole repo:
   ```bash
   git ls-remote origin refs/heads/main
   git rev-parse HEAD
   ```
2. **If the commit hash matches local `HEAD`:** There are no new GitHub updates — skip scanning and proceed directly to Phase 2.
3. **Only if `origin/main` has a newer commit:** Fetch and trace **only the files that changed** since the last synced commit:
   ```bash
   git fetch origin
   git log --oneline --format="%h %ci %s" HEAD..origin/main
   git diff --name-status HEAD..origin/main
   ```
4. Sync only those updated changes into your local branch before making edits:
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
