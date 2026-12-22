# Games and files

How to open, save and share games, set up a position, and install endgame tablebases.

***Menu*** means the main menu: tap the top left corner of the screen (White's clock or name), or swipe in from the left edge.

## Game library

Search, **Favorites**, **Files**, **Cancel** and **Save game** stay in place as you scroll. Scroll to the top of the games for **Select**, **Filters**, **Stats** and any available undo. With a keyboard, use Tab and Shift+Tab to move between controls and the arrow keys to browse games.

Choose **Menu > Game library > Save game** to keep a PGN copy of the current game with its comments, variations and annotations. Saving a changed game adds another copy. Identical PGN text is skipped. Search by player, event, date or the first few moves and select **Favorites** to narrow the list.

Type words in any order in **Search library**. Each word must match part of the same game. For example, `sicilian polgar` finds a game by Polgár with Sicilian in its opening header. You can mix names, openings, collections and tags. Search ignores case and common Latin accents. Use **Filters** for an exact tag or collection.

Tap a game to preview it. Check **Favorite** to keep it in your favorites. **Open** starts at the initial position in Edit Game mode. To return to the previous board, use **Menu > Game history**. Clearing history leaves saved games alone.

Choose **Files > Storage details** to see the game count and space used across the whole library. Tap **Hide storage details** to collapse it. The list shows a warning when you reach either limit.

Choose **Files > Import PGN** to import one UTF-8 file at a time. An empty library also offers **Import PGN** directly. Use headers for multiple games and end each with a result or `*`. A file can contain up to 500 games and use up to 2 MiB. Each game can use 256 KiB. The reader limits move symbols to 2,048 and nested variations to 32 levels. If a game fails validation or the collection would exceed 500 games or 16 MiB of PGN, the whole import is canceled.

Games have no expiry. The library is private to this installation. **Delete from library** asks for confirmation and leaves exported files alone.

### Organize and find games

Tap a game, choose **Organize game** and enter collections such as `Club matches, Training` and tags such as `pins, endgame`. Type to see existing names. Choose **Save** to apply the changes. A game can belong to several collections without taking up another game slot.

Use up to eight collections and eight tags per game, each up to 40 characters on one line. Commas separate names. Capitalization does not distinguish names. To remove a membership, erase its name and save. A name disappears from the choices when its last game leaves the group. Your PGN stays unchanged.

Choose **Filters** to select a collection, a tag or a result (`*` means unfinished or unknown). Tap **Apply** to show games matching all your choices, search text and **Favorites**. You can also search for collection and tag names or for ECO, opening and variation information supplied in PGN headers. **Filters > Reset** clears all these restrictions.

### Review results

Choose **Game library > Stats** to see the results of all matching games. Narrow the list first with search, Favorites or Filters to review a collection, tag or opponent. Each saved game counts once. The overview shows White wins, draws and Black wins. Percentages use finished games only, so a win, a draw and an unfinished game give White a 50% win rate. A dash means there are no finished games.

Tap **All matching games** and choose a player to see wins, draws and losses from that player’s side. Switch between **By opening**, **By opponent** and **By color**. Groups with more games appear first. Closing Stats returns to the same library view.

Tap a group name or total to list its games in library order. Tap a result with a nonzero count to see just those games. Use the result menu above the list to switch between results, including **Unfinished** when available. For example, a player’s **Wins** include games they won as Black.

Choose a game to read its saved PGN, including comments and variations. Use **Back** to return to the same list, then again to return to the report. Reading a game leaves your current board and the library’s undo history in place.

Choose **Replay** in the PGN window to open a separate board at the saved starting position. **Next** shows the move you’re about to play. At a fork, tap **Choose move** and select the main line or a variation. The board highlights the destination and shows the move’s annotations below it or alongside it. Scroll longer comments to read them in full.

Scroll the move list to browse without moving the pieces. Tap a row to jump to the position after that move. The current row is highlighted and expands to show the turn or result and any comment. Indented rows belong to variations. **Variation 1.1** means the first alternative inside Variation 1.

**Notes** lists moves with comments or annotation symbols such as **!** or **?**. Choose one to jump straight to it. The button appears only when the game has annotations.

Use the left arrow to step back one move along the selected line and try another continuation. **Start** returns to the initial position. The flip button affects only the replay board. **Done** or **Back** takes you back to the saved PGN.

Names come from the White and Black PGN headers. Capitalization and surrounding spaces are ignored. Missing names and names longer than 256 characters appear as unknown opponents. Games with the same name on both sides remain in the overview and are excluded from that player’s results.

Opening groups use the PGN’s ECO code and opening name, ignoring variations. If both are missing, Pawncraft checks the main line against its opening database for games from the standard starting position. Other unclassified games appear under **Unknown opening**. This lookup does not edit saved headers.

### Work with several games

1. Narrow the list using search, Favorites or Filters, then tap **Select**. Tap individual games or **Select all matches**. The count shows how many of the matching games you selected. Tap a checked game to leave it out.
2. Choose **Organize**, then **Add** or **Remove**. Enter the collection names or tags to change and tap **Save**. Other names stay in place. Removing a name leaves the game in the library. If any game would exceed a name limit, the entire edit is canceled.
3. To reverse the latest batch edit, choose **Undo last batch edit** in the library and confirm. This works after restarting and includes changed games now hidden by filters. A new batch replaces the undo step only if it changes something. Deleting a changed game or changing its collections or tags also clears the step. Undo stays on this device and is excluded from backups.

To share selected games instead, choose **Export PGN** and create a new file. Games appear in list order with their annotations and variations. In a multi-game file, a game without headers gets an unknown Event header to mark its start. PGN omits library favorites, collections and tags. For a selection larger than the 2 MiB import limit, export smaller groups or use **Back up all** to move the whole library.

### Move or back up a library

1. Once you have saved a game in **Menu > Game library**, choose **Files > Back up all**. Save the new `.pcgames` file outside the app. It contains every saved game, including collections, tags, annotations and favorites, even when a filter hides some games. The file is unencrypted. Choose a private location.
2. Wait for the verified backup message before clearing app data or uninstalling. Keep the previous backup until the new one is verified. A provider that cannot read back the new file may leave an incomplete copy.
3. On the other device, open **Game library > Files > Restore backup**, select the file and choose **Merge games**. An empty library gets the original order. Existing games stay in place. New games appear first. Identical PGN text is added only once and remains a favorite if either copy was starred. Identical games keep the collections and tags from both copies. If combining names would exceed either eight-name limit, the entire merge is canceled.

Libraries without collections or tags still produce version 1 backups. Organized libraries use version 2. This app reads both versions. Update older installations before restoring a version 2 backup. The 16 MiB limit covers PGN content. Names and their length fields add at most 1,298,000 bytes per backup.

If the backup is damaged, unsupported or would exceed 500 games or 16 MiB of PGN, the merge is canceled. The current board, history and settings stay on the device. For a chess app that reads PGN, use **Export PGN** in a game preview.

## Where the app keeps files

Pawncraft keeps imported files from the File menu in a folder called `DroidFish` in its own storage. It needs no storage permission for that. You do not have to find this folder: two commands move files in and out.

| To… | Use |
|---|---|
| Bring files into the app | *Menu > File > Import files…* |
| Write the current game where you want it | *Menu > File > Export game…* |

**Import files…** opens Android's file picker. Choose one or more files, from the phone, an SD card, a cloud drive or Downloads. The app puts each where it belongs:

| File | Used as |
|---|---|
| `.pgn` | Games: open with *Load game from PGN file* |
| `.fen`, `.epd` | Positions: open with *Load position from file* |
| `.bin`, `.abk`, `.ctg` + `.ctb` + `.cto` | [Opening books](openings.md#your-own-book) |
| `.rtbw`, `.rtbz`, Gaviota files | [Endgame tablebases](#endgame-tablebases) |
| `.nnue`, and files without an ending | [Engines](engines.md#add-an-engine) and their networks |

A file with the same name is replaced. Other kinds of files are skipped.

> If you prefer the shared `/sdcard/DroidFish` folder of earlier versions, for a file manager or USB, choose *Menu > File > Use shared DroidFish folder…* and allow access to all files. The Google Play version does not offer this.

## Open a game

*Menu > File > Load game from PGN file*: choose the file, then the game.

- The **search field** above the list of games filters it as you type.
- Tap and hold a game to **delete** it from the file. The menu of that screen has *Delete File*.
- The **folder button** below the board opens the last file again, at its list of games.
- With a PGN file open, tap and hold the arrows below the board for *Load Next Game* and *Load Previous Game*.

Other ways to get a game onto the board:

- **From the clipboard**: tap and hold the board, then *Clipboard > Paste from Clipboard*. The app recognises a game (PGN) and a position (FEN).
- **From another app**: share or open a PGN file there and choose Pawncraft.

## Save a game

*Menu > File > Save game to PGN file*: choose a file. In a file that already has games, tap one of them to say where yours goes: **Before Selected**, **After Selected** or **Replace Selected**. Tap and hold a game there to delete it from the file.

To get games out of the app:

- *Menu > File > Export game…* writes the game on the board, with variations and comments, to a new file in a place you choose.
- *Menu > File > Export PGN file…* copies one of the app's PGN files, with all its games, to a place you choose.

Both write a new file and never overwrite an existing one.

**Saved for you**: whenever a game is about to be thrown away, for example by *New Game*, the app keeps it. *Menu > File > Load deleted game* lists the last 20.

Before saving, you may want to fill in the players and the result: *Menu > Edit Game > Edit Headers*, or tap and hold the move list. See [Analysis](analysis.md#go-through-a-game) for comments and variations.

## Share

Tap and hold the board:

| Choice | Sends |
|---|---|
| **Share Game** | The game as a PGN file, for another chess app |
| **Share as Text** | The game as text, for a message or an e-mail |
| **Share as Image** | A picture of the position |
| **Clipboard** | *Copy Game to Clipboard*, *Copy Position to Clipboard* |

## Set up a position

*Menu > Edit Board* opens the board editor.

- Pick a piece beside the board, then tap squares to place it. Tap the same square again for the other colour, and once more to clear it.
- With nothing picked, move pieces by tapping the square they are on and then the square they go to.
- The editor's own menu (left edge) sets the side to move, the castling rights, the en passant square and the move counters. It can also clear the board or restore the starting position.
- **OK** puts the position on the main board as a new game. The app refuses positions that are not legal, because engines cannot handle them.

To load a position from a file instead, use *Menu > File > Load position from file* (FEN or EPD). To paste one, use the clipboard as above.

## Endgame tablebases

Tablebases hold the exact result of every position with few pieces. With them the app can show, and the engine can play, perfect endgames.

1. Download the files on the phone: Syzygy (`.rtbw`, and `.rtbz` if you want) or Gaviota (`.gtb.cp4`). Tablebases with up to 5 pieces are a sensible size for a phone.
2. Import them with *Menu > File > Import files…*.
3. Check *Menu > Settings > Endgame Tablebases*.

| Setting | Effect |
|---|---|
| **Show Hints** | Tap a piece to see the result of each of its moves on the squares |
| **Edit Board Hints** | The same in the board editor, for other squares the piece could stand on |
| **Probe at Root** | Before the engine thinks, remove the moves the tablebases show to be worse |
| **Engine Probing** | Let the engine look positions up itself, if it can |

A hint such as `+12` means a win in 12 moves, `-12` a loss, `0` a draw. Syzygy files give `W`, `L` or `0`, with the number of moves to the next capture or pawn move where available.

For a [network engine](engine-on-your-computer.md), the tablebases have to be on that computer. Enter their folders there under *GTB Network Directory* and *Syzygy Network Directory* in the same settings.

## How games are read and written

*Menu > Settings > PGN Settings* decides whether variations, comments and move marks are shown, imported and exported. Files are read as UTF-8 text.

More detail: [user manual, saving and loading](../reference/manual.md#10-saving-and-loading-games-and-positions).
