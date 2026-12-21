# Agent handoff: keyboard sticky frame sync

> **English** · [Русский](./handoff.ru.md)

Status as of 2026-12-21: **WIP branch, do not merge to `main` and do not publish to npm.**

## Where work stopped

- Branch: `fix/keyboard-sticky-frame-sync`
- Base: `v0.2.0` (`937b5cf`)
- Commits on the branch:
  - `0da7793` — revalidate the ReactLynx 0.125 declaration exception; keep strict check until 2027-01-20.
  - `9bb038b` — synchronize IME corrections with Lynx layout and handle interrupted shows.
  - `6263f6b` — verify IME visibility on control regrant during interrupted hides.
  - `fcf42c3` — record physical IME frame and handoff measurements.
- Working tree was clean; no stash. The branch is not merged and was not published.

## Completed in this WIP

- Fixed rapid close/reopen pauses and false reversals caused by interrupted IME animations.
- Send `keyboardmotion` before layout so the panel and a main-thread spacer can move in the same frame.
- Handle Android control regrant during an interrupted hide by checking a fresh window snapshot and IME visibility.
- Keep the public API unchanged.
- Added Android unit coverage and committed measurement tables plus trace SHA-256 in
  `test/keyboard-motion-android/measurements.json`.
- Previous session reported package checks, Android tests, independent code review and a manual
  iPhone reverse-gesture check passing. Re-run checks after any change.

## Release blocker — still open

Measured on Pixel 9 (Android 17, Gboard, 1080x2424, density 2.625), Release QA host
(Lynx 4.2.0, ReactLynx 0.126.1), archive SHA-256
`ba1c16ec1712461faccc9ef7ae4288cd7d11bcf4b7c200e076c1bc88345fe4ad`, source `6263f6b`:

- Gboard can still fully cover the field on a cold opening for up to about 67 ms
  (4 frames at 60 Hz in the final diagnostic build).
- Gboard can cover the field on an early Back for up to about 83 ms
  (about 10 frames at 60 Hz in the final diagnostic build).
- A natural late height correction was captured only at 60 Hz on the final diagnostic build.
  No natural late correction was captured on the clean archive.
- Forced-correction tests are not proof of physical alignment; full occlusion remains possible
  at cold start and on early Back.

Do not treat this branch as release-ready until physical Gboard occlusion and the missing
clean/120 Hz evidence are resolved on device.

## Experiments not kept in source

- Diagnostic builds with probes, forced corrections and temporary timing curves.
- Early `onPrepare` height query experiments that were not retained as a separate path.
- Automated iPhone gesture via `agent-device` failed; the reverse gesture was checked manually.
- Raw Perfetto traces/videos, tarballs and the separate `damari-keyboard-qa-020` QA directory
  are local, untracked QA data and are not part of Git. Only the tracked CSV/JSON evidence above
  is retained.

## Recover and continue

```sh
git fetch origin
git switch -c fix/keyboard-sticky-frame-sync origin/fix/keyboard-sticky-frame-sync
bun install --frozen-lockfile
bun run check
bun run check:android
```

For iOS on a configured Mac: `bun run check:ios`. Next work is device QA for the two remaining
Gboard overlap cases and a clean 120 Hz natural-correction capture; then decide whether to merge
and prepare a release. Other unrelated worktree branches were reachable from `origin/main` and
contained no unique commits at handoff time.
