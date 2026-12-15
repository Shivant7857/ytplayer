# Project Collaboration Rules (`ytplayer` / Beta)

All contributors and AI coding agents working in this repository **must** follow this workflow on every task, bug fix, or feature update.

## 1. Fast GitHub Check & Incremental Sync Before Any Work
- Before making any edits or starting a new feature/fix, do a **fast hash/timestamp check** against GitHub (`origin/main`) without scanning the entire repository:
  ```bash
  git ls-remote origin refs/heads/main
  git rev-parse HEAD
  ```
- If the remote commit hash matches local `HEAD`, **skip full repo scanning/pulling** and start work immediately.
- Only if the remote hash differs, fetch and trace **only the updated files** since your last synced commit (`git fetch origin && git diff --name-status HEAD..origin/main`), then apply those updates (`git pull --rebase origin main`) before writing new code.

## 2. Verify Every Bug Fix & Change Before Pushing
- Never push unverified code or assume a fix works from inspection alone.
- After implementing a bug fix or feature:
  1. Build and/or run relevant tests (for example, `./gradlew testDebugUnitTest` or `./gradlew assembleDebug`).
  2. Explicitly verify that the reported bug is fixed (reproduce -> confirm fixed) and no regressions were introduced.
  3. Check `git diff` and `git status` to ensure no build artifacts, `.apk` files, or `local.properties` secrets are staged.

## 3. Mention the Update & Beta Status on Every Push
- This project is currently in **Beta** (see `versionName` in `app/build.gradle.kts`, currently `beta 28` on `main`).
- Every commit and push to GitHub must clearly state:
  - What was added, changed, or fixed (e.g., `fix: ...`, `feat: ...`, `docs: ...`).
  - Which beta version/update it belongs to and how it was verified.

## 4. Push Verified Code to GitHub
- Once verified, commit cleanly and push to `origin/main`:
  ```bash
  git push origin main
  ```
- For detailed step-by-step commands, use the workspace skill at `.agents/skills/github-collab-workflow/SKILL.md`.
