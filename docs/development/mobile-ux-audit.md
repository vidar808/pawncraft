# Mobile screen space audit

[Issue #66](https://github.com/vidar808/pawncraft/issues/66) · 19 December 2026 · [Review checklist](../../qa/mobile-ux.md)

**Defer bookmarks.** The play board already uses nearly all the width on a compact phone. The first problems appear in the screens used to find and study a game. Adding an icon to every move would compete with notation and variation labels.

## Decisions in priority order

1. **Keep the selected replay move readable.** On an annotated game at 130% text, the Replay title wrapped one letter per line. Choosing a note changed the board but hid the move. [Issue #67](https://github.com/vidar808/pawncraft/issues/67) tracks the layout fix.
2. **Give saved games more space.** Prototype a shorter library header. Keep search, Favorites, Cancel and saving a game easy to reach. Try grouping Import PGN, Back up all and Restore backup under a labeled file menu in place of the two file rows. In an empty library keep Import PGN direct. Show storage details on demand while keeping capacity warnings visible. Check that the compact portrait case shows at least two complete games at 130%, and that the first game is visible in short landscape. Compare taps for import, backup and restore, test keyboard focus and preserve batch undo. These are proposed targets.
3. **Keep the play toolbar stable.** Leave Quick Play, Flip, Back and Forward direct. The compact Tools menu already groups three optional shortcuts. The left drawer showed 14 entries on the larger phone. On short landscape, Game library needed a scroll. Avoid adding another top-level destination there.
4. **Revisit bookmarks after the library check.** Test a single action for the current replay position through the existing Notes area. Include games with no annotations, where Notes is currently absent. Test finding a saved position in another session before committing to a design. Keep the active board and original PGN untouched.

## What fit on screen

Measured on a disposable Android 14 API 34 x86_64 emulator with English UI, two-player mode, default theme and animations disabled. Source `b65367f308157bdd21b4af8b1b9ca1741fa49d17`, debug APK SHA-256 `b827da1badf9e97fb01b6bf291c9f5bfa8ebdae98507abdc18038a2d073a2dc1`. The smaller cases used display overrides on the same emulator.

| Display in px | Density | Text | Board view in px | Direct play toolbar actions | Complete games visible out of six |
|---|---|---|---|---:|---:|
| 1080 × 2340 | 440 dpi | Default | 1080 × 1080 | 7 | 6 |
| 640 × 1136 | 320 dpi | 100% | 640 × 640 | 5 | 2 |
| 640 × 1136 | 320 dpi | 130% | 640 × 629 | 5 | 1 |
| 1136 × 640 | 320 dpi | 130% | 542 × 544 | 5 | 0 |

The board measurements are the bounds of the chessboard view. Toolbar counts include Tools when present and exclude the clocks, mode switch and board squares. Count complete game rows in the library before scrolling. A partially visible row does not count.

- On compact portrait at 130%, usage and the seven action buttons occupied 434 of the list's 647 px. On short landscape the list had only 169 px. A scroll was needed to see any game. This is a space problem even when the actions can be reached.
- In both compact orientations at 130%, Quick Play showed the clock, side, strength, Cancel and Start Game. Tools offered the last file, engine analysis and book hints. The right drawer kept game actions separate. No opponent was started in this walkthrough.
- The play screen's opening panel at 130% portrait showed its heading and column labels before scrolling. Check the visibility of actual moves before allocating more vertical space.

## Reproduce the replay case

1. Import [the six example games](../../qa/fixtures/mobile-ux.pgn) into an empty test library. Set font scale to 1.3 and start with 640 × 1136 px at 320 dpi. Repeat at 1136 × 640 px.
2. Tap White's clock, open **Game library** and choose **Stats**. Tap the total for all matching games. Open the Ada–Ben **1-0** game and tap **Replay**.
3. Compare the title, board area and history at the start and after **Notes → 1. e4!**. The fork changes Next to Choose move. Verify the move label, status and access to the comment. Use Done and Back to return through the PGN and report. Cancel the library and check the live board.
4. Compare screenshots and Android UI hierarchy bounds for `replay_heading`, `replay_surface` and `replay_history`. Capture each state separately. At the baseline the heading was 308 px high, leaving 59 px for portrait history at the start and 19 px at the fork. Landscape history had only 4 px.

The walkthrough covers touch and view geometry on one emulator. Physical devices, TalkBack speech, external keyboards, other locales, themes and user preference testing remain open.

## Follow-up measurement

The separate [#67](https://github.com/vidar808/pawncraft/issues/67) candidate `7c17f4b74dea83b1c020c7d97c2a46c7cefda998` stacked the actions below a single-line title on both compact screens. The same 1. e4! selection was readable without reducing the board area or changing the font scale. Longer comments still require scrolling.

| At 130% text | History at the fork, before → after | Board container, unchanged |
|---|---|---|
| Compact portrait | 19 → 173 px high | 544 × 463 px |
| Short landscape | 4 → 158 px high | 520 × 448 px |

Debug APK SHA-256 `6c45a3447212862d82b1e358d62d866dbdf3a1d2d1dba3bd666af2976386a643`. Returning to the play screen preserved the library database hash on both runs. Integration and broader device checks are separate.

At 1080 × 2340 px with default text, the heading and buttons still shared a single row. The history was 739 px high at the fork. The four focused replay tests passed on that layout. The two compact cases were separate touch walkthroughs with UI hierarchy captures.
