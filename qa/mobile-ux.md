# Mobile UI review

Use this check for Android changes that affect what a player sees or how they navigate. It applies to new controls, label changes, visibility, gestures, dialogs and menus. Skip it for work with no user interface impact.

## Before editing

Name the player's task and where it starts. Count the always-visible controls you would add or remove. Explain why a new control needs to be visible during play. Check whether an existing action, a selection, or a labeled menu can serve the same task. Keep frequent actions direct. A long press or an unlabeled gesture alone is hard to discover.

## Before integration

Compare the same task, data and settings before and after the change. Use a regular phone at default text size, then a compact phone in portrait and short landscape at 130% text. For a reproducible example use 640 × 1136 and 1136 × 640 px at 320 dpi on a disposable emulator. Record the actual dimensions, density and font scale. These sizes are review cases, not device support limits.

1. **Check the first screen.** Count fully visible game or move rows. Check the actual board and clock space on play screens. Look for orphaned letters, overlapping controls and a keyboard covering the current action. Include an empty state and a populated or longest relevant state when they differ.
2. **Do the task.** Tap the main action and an alternative, then cancel or go Back. Verify focus, selection, scroll position and the live game. Check that every new action has a clear label and a reachable target. Compare controls with the project's 48 dp play buttons. Never shrink system text to make the check pass.
3. **Test the tightest state.** Open a fork, pick a long label, or display an error. A visible button does not establish that the content it controls is readable. For library replay use the [six example games](fixtures/mobile-ux.pgn) and the [audit walkthrough](../docs/development/mobile-ux-audit.md#reproduce-the-replay-case).
4. **Check access.** Follow the relevant keyboard and TalkBack procedures in [UX-02 and UX-03](manual-checks.md). Keep speech, focus and physical device results separate from automated view assertions. Use only synthetic data in shared captures.

Record the outcome in the issue or PR. A new inaccessible action, unreadable task content, or loss of the active game needs correction before integration. Explain any trade in space or extra taps and have the reviewer check it. Mark missing checks **NOT RUN** or **BLOCKED** with the reason. Keep the corresponding qualification open.

## Review record

- Task and route, including what remains visible during play
- Before and after counts or bounds, changed taps and rationale
- Commit, APK SHA-256, device/API, display settings and screenshot or measurement references
- Touch, keyboard, TalkBack and return path outcomes, including gaps
- Decision and any follow-up issue

The [worked review](../docs/development/mobile-ux-audit.md) illustrates a failure that passed ordinary device checks. The QA runner checks that contributors can find this page. A reviewer assesses the interface.
