# DraftMate

Unofficial Android draft helper for Mobile Legends: Bang Bang. A floating button opens a panel over the game. Android 8 or newer.

## Install
0. Coming from version 1.13 or older: uninstall that one first. Version 1.14 has a new signing key, so Android will not install it over the old app.
1. Copy `DraftMate.apk` to the phone, open it and allow installs from that app.
2. In DraftMate, allow **Show over other apps**. If Android greys it out: App info > menu > **Allow restricted settings**, then try again.
3. Allow **Start with Mobile Legends** (usage access) and **Keep running in the background**.
4. That is all: the helper starts by itself, waits for the game, and starts again after a reboot. When the game opens, Android asks to share the screen for pick detection. Choose the whole screen. Android does not let apps skip this question.
5. In a match, tap the floating button. Choose your own hero once; enemies fill in by themselves.

## Item bar
- Shows your six items over the game in buying order. The next one is outlined and named with its shop tab.
- Buy the item in the game yourself, then tap its picture in the bar to tick it off.
- Drag the text to move the bar, tap the text to open the full panel. Switch it off with **Item bar** in the panel.
- Item pictures and shop tabs come from other projects' data and may differ from the current patch.

## Builds
- **The game buys for me** (default): save the hero's six items in the game once. In each match the bar shows only which items to change in that build, usually one or two, and nothing else moves. Meant for the game's own automatic buying.
- Open the shop once in a match (Recommended page): DraftMate reads the build that is really active and compares with that. After you change it, open the shop again and the change disappears from the bar.
- Hints about the shop disappear by themselves: after 15 seconds when part of the list was read, otherwise after 3 minutes.
- Open the scoreboard at any time: enemy heroes and their items are read. Anti-heal, armor, magic defense and lifesteal change the advice, and items you already own are never replaced.
- **I buy myself**: the bar is a shopping list in buying order.
- DraftMate never taps in the game.

## Updates
- **Update now** refreshes hero data and installs a newer app version.
- **Update automatically** checks every time Mobile Legends starts (needs usage access) and installs on Wi-Fi within the first 90 seconds, before pick detection begins. If that is too slow it tries again after the game. A version you decline is not offered again; **Update now** still installs it.
- Android asks for permission to install, and to confirm at least the first update. Later ones may install without asking (Android 12 or newer).
- App updates are read from `github.com/2kalxx/draftmate` (branch `main`, files `update.json` and `DraftMate.apk`). The repository must be public. Until it exists the app says that no update has been published.
- To publish: raise the version in `AndroidManifest.xml`, run `KS_PASS_FILE=<password file> ./build.sh`, then `./release.sh <repository folder>`, commit and push.
- Every download is checked against its checksum, and Android rejects files not signed with the same key. The key is in `keystore.enc`, locked with a password that only the owner has.
- `update.json` stays at 1.13 until the version after 1.14, so that old apps do not try to install a file they must refuse.

## Automatic detection
- **Draft:** portraits beside the draft are matched to hero pictures. These are guesses: yellow button, yellow ring. Tap a wrong one to remove it.
- **Loading screen:** hero names are read as text and replace the guesses: green button.
- After all ten heroes are confirmed it pauses for 5 minutes. **Look at screen again** restarts it at once.
- Android asks for screen sharing each time detection starts, and may end it when the phone locks.
- Pictures are processed in memory on the phone. Nothing is saved or sent.
- Checked on a screen recording from a real phone (December 2026, match against bots): the loading screen gives all ten heroes in every tested frame, the draft gives the user's own hero, and menus, shop and match give nothing.
- Either team can be on top of the loading screen; the red and blue bars tell them apart. Checked on two real screens, one of each kind.
- The Start tab shows what the last look saw, how long it took, or what went wrong.
- The own hero on the loading screen is found by the green player name (21 of 22 real frames; it looks again when it misses), or by the player name read in the draft, which stays on the phone.
- Enemy picks in a draft could not be checked on a real recording yet, because that mode hides them. Test: the portraits of all 134 heroes, normal and mirrored, placed in the empty enemy slots of the real draft screen: 251 of 268 found, no wrong hero.
- Simulated loading screens: 299 of 300 heroes read, no wrong hero. 20 real end-of-match screens: nothing detected, as it should be.
- Skins can hide a hero during the draft. Names need Latin letters (for example English, Indonesian, Spanish).

## How the setup is chosen
- Start from the current builds for your hero and lane.
- Each enemy adds needs (healing, dive, magic burst, crowd control, tanks). Enemies that beat your hero count up to 3x.
- Items, boots, emblem talents and spell change when a need is large enough. Changes are outlined in yellow with the reason.

- **Fit** (0 to 100) is how often your hero's own recommended builds use the item. **Counter** (0 to 100) compares it with the best counter item against these enemies. Both are used to choose swaps. They are not win rates.

## Assumptions and limits
- Android only: iOS does not allow apps to draw over games.
- The app only looks at the screen. It never taps, changes or reads the game's files. Moonton may still count it as a third-party tool, so there is some account risk.
- Items, emblem and spell must be set in the game by hand. Automated taps could put an account at risk.
- Item swaps mostly use the dataset's own "use when" options. Threat weights, talent swaps and spell swaps are this app's rules, not measured win rates.
- Matchups list only each hero's strongest and weakest opponents. Percentages are win-rate differences, not win predictions.
- Data: github.com/bbalcarse01/mlbb-coach-data, a third-party project with no stated licence. Get permission before publishing this app. If it goes offline, the last copy keeps working.

- Text models: PP-OCRv3 via RapidOCR (Apache-2.0). Runtime: ONNX Runtime 1.20.0 (MIT). Hero pictures belong to Moonton.
- On phones that cannot load the runtime (some with 16 KB memory pages) detection switches off and manual entry still works.

## Build and test
`node test/engine.test.js` and `./build.sh`. Keep `signing.jks`: updates must be signed with the same key.
