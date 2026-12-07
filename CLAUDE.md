# Kite: house rules

Kite is a personal web browser (Edge's replacement) for one person on one Android phone (Pixel, Android 13+),
sideloaded. It lives in TheProbyte/kite. It is Bloom's (TheProbyte/kade-launcher), Vault's (TheProbyte/vault),
Notes' (TheProbyte/notes), Crate's (TheProbyte/files) and Chime's (TheProbyte/clock) sibling: same look, same code
habits. Read this before changing anything.

## Build

- GitHub Actions is the only compiler that ships. Every push runs `testReleaseUnitTest` and builds; pushes to
  the default branch are also signed and published as `build-N` (versionCode = run number, versionName `0.1.N`,
  the file `Kite-0.1.N.apk`).
- Gradle never sees the signing key. The `build` job makes an unsigned APK with no secrets; the `release` job
  signs it with `apksigner` (key from repo secrets `KEYSTORE_B64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`),
  deletes the key, and publishes with `gh`. Never commit a keystore, never add a fallback key, never add
  signing to Gradle.
- No third-party actions. GitHub's own actions are pinned to commit SHAs (keep the `# vX` comment).
- Every dependency is checked against `gradle/verification-metadata.xml`. After changing dependencies,
  regenerate it: `./gradlew --write-verification-metadata sha256 testReleaseUnitTest assembleRelease assembleDebug`.
  The wrapper is pinned by `distributionSha256Sum`.
- Fonts (Fraunces, Outfit, Space Mono, Righteous, Space Grotesk; all OFL) live in `app/src/main/assets/fonts/`.
- CI boots an emulator and screenshots every screen over made-up tabs, favorites and history on every push (job
  `screens`, artifact `screens`, plus `crashes.txt` and `frames.txt`); started by hand (workflow_dispatch) with
  `shots`, it photographs only those. The hooks live only in `app/src/debug` (`DebugHooks`); release builds get the
  no-op in `app/src/release`. Shots never fetch a page: `DemoPages` draws made-up sites under `.example` from words
  (only while `DemoPages.on`). Add new screens to `.github/screens.sh`. Always start the app with a `shot`: the hooks
  switch to the plain fade (`Ease.simple`), and the emulator's software graphics crash on the eased one.
- Local check (if an Android SDK is around): `./gradlew testReleaseUnitTest assembleRelease`.

## Code

- Plain Kotlin, one module, package `com.theprobyte.browser`. No Jetpack Compose, no AndroidX, no XML layouts.
  No dependencies at all (JUnit and org.json for JVM tests only). Pages are drawn by Android's own WebView.
- Custom Views drawn on Canvas. Paints, RectFs and Paths are made once and reused. Redraw only while
  something is moving (`Spring` + `Motion.run`). Use `Motion`'s springs and `Buzz` kinds, never new constants.
- Comments say what the person sees. Text lives inline (no strings.xml beyond the app's name), in a short,
  warm, plain voice: sentence case, no exclamation marks, numbers as digits. No dialogs: use the undo pill.
- Numbers that change in place use tabular figures (`fontFeatureSettings = "tnum"`).
- Commits: small, one change each, message says what changed for the person using it.

## Rules (these are not style; don't bend them)

- Kite itself sends nothing about the person: no accounts, no sync, no search suggestions as you type (nothing goes
  to the search engine before Go), no usage numbers (`MetricsOptOut`). The internet is for the pages opened and for
  Kite's updates (`Updater`: this repo's GitHub releases). Google's Safe Browsing stays on (the WebView's own).
- Pages can't act by themselves: a new tab only from a tap (`onCreateWindow` with a user gesture), another app only
  from a tap (`shouldOverrideUrlLoading`: `intent:` links lose their component and selector, `browser_fallback_url`
  must be http(s)), no file or content access, no mixed content. Camera, microphone and where you are: the pill asks
  first (`asks`), then Android; unanswered is no. Allowed once, a site may again without the pill (`Site.allowed`; This
  site shows it, a tap asks again), never in a private tab.
- Kite's own scripts on a page only answer cookie banners and hide things (`PageTidy`: a banner's own reject button, the
  empty boxes ads leave, what you hid there; selectors checked by `Sites.safeSelector`). Only Reader view, when you ask,
  reads a page (`assets/reader.js`): it hands back words and picture addresses, which Kite writes out itself, escaped;
  the page's HTML and scripts never come along.
- Private tabs (`Tab.isPrivate`) never reach history, tabs.json or the kept pictures (`Shots`) and read nothing from the cache. Android's WebView
  has one cookie jar, so once the last one closes (or at the next start) the sites only they went to are forgotten
  (`Private`, `Forget`); the menu says so. Peeked pages aren't kept in history either.
- Trackers (`Trackers`, `assets/trackers.txt`, plain hosts) are never asked for unless the page is on that site.
  What's typed is a search unless it's clearly an address (`Address.resolve`); `javascript:` typed is searched.
- `allowBackup="false"`. History and favorites (`Store`, SQLite, one writer in order) and tabs (`tabs.json`, temp
  file then rename) stay on the phone. Crash logs (`CrashLog`) hold stack traces only, never addresses.
- Thumb first: everything you press lives in a `Page`'s bottom dock or low on the screen; the top is for reading.
  Closing and taking out are taps, and the pill always brings them back; clearing site data is held (`HoldPill`).
  Kite's bars never sit over a page for long. A page runs on under the line the dock melts into: the person asked,
  December 2026, for a gentle fade in place of a strip. The line answers touches only around the site's name, so the
  rest of a site's own bottom bar is always reachable. With the dock never melting, a page ends above the dock.
- Kite fetches a site's own big icon (its touch icon, `TouchIcons`) only from that same site, over https, never for a
  private tab. Desktop site's script (`Web.WIDE`) only widens the page's viewport and says the screen isn't touched.

## Where things are

| File | What it does |
|---|---|
| `MainActivity.kt` | The one activity: a stack of `Screen`s on the house springs (`Way`: SLIDE, RISE, FADE), back gestures, the system pickers (`launchForData` for a page's file chooser), `note` (the pill); `takeIntent`: a link (VIEW), a web search, shared or selected words ("Search in Kite") open in the new tab you're on or a new one (`BrowserScreen.openOutside`) |
| `KiteApp.kt`, `Prefs.kt` | Start-up, `Buzz` kinds, `CrashLog`, `BuildInfo`; settings (engine, trackers, cookies, dark pages, hiding the dock, text size, tab cards' size, history kept, the trackers count, look, vibration) |
| `BrowserScreen.kt` | The browser (each page tidied when it loads, `tidy`; pull past the top to reload, `PullDot` from `KiteWeb`; hold the line for the top; Hide something: the dock's pick row, Bigger, Hide; Peek from a held link; private tabs and `privateGone`; Forget all, held; downloads shown in Crate when it's there; Send to Notes; Save as PDF through Android's print page): the tab's page fills the screen under the status bar (its `theme-color` drawn under the bar, icons light or dark to suit), the dock (`DockBox`): a grip, back, the address pill, the menu (tap, or hold and slide onto a choice: `Hold.attach`); a swipe up on it (or on the line) brings the tabs up under the finger (`Riser`: `TabsScreen` goes on at once and is drawn in as far as the finger has gone, `reveal`, never past all the way; the dock is then `handed` to it: hidden here, its buttons kept as a drawing, `dockPicture`, which the tabs page carries up and shrinks into the middle card; let go past a third or flicked, it lands with no overshoot, else it shrinks back into the dock; TalkBack gets Show tabs as the dock's action). While reading it melts into `ReadLine` (Bar.kt: a soft fade at the foot of the screen with the site, and only with Settings › Pages › How far you've read (off at first) a dot sliding down a short upright track beside it (never a line filling across, which read as loading); the page runs on under it; it takes touches only around the name; slide it sideways for the next tab, `Riser.onLine`): after `meltAfterMs` (3.5 s) of quiet, a scroll down, or a flick down on the dock (`DockBox` takes a mostly-down drag; sideways stays the address's, for tabs); only a tap on the line brings it back (scrolling up doesn't, nor another tab; a swipe up on the line: the tabs) (`showDock`, `applyMelt`: narrowing and sinking from its foot, buttons fading first). A page that melts runs to the top of the screen too (`edge`): below the status bar near its top, and slid up under the bar and the camera once read a little way down, moved as a translation and laid out again only where it lands (`stageTop`), so at rest it always ends where the screen does. Settings › Pages › Melt the dock off: the dock stays and the page ends above it (`fitStage`). Tabs (`newTab`, `select`, `close` with undo, `closeAll`, `step` for sliding the pill), `thumbNow` (PixelCopy of the whole page as shown, at `Shots.SCALE`, only while the browser is on top; taken again 900 ms after a page finishes; kept on the phone too, `Shots`), Back (the page's history, then a tab a link opened closes to its opener), downloads (DownloadManager), held links and pictures (`held`), the address's menu (`linkMenu`), the menu, kept short (Forward, Favorite, Reader, Share, Find as tiles; two across: New tab, Desktop site or Mobile site on a page (`desktopSite`: the computer's version, an m. address taken to the main site; Private on the new tab page), Favorites, History, Downloads, Settings; on a page This site; held Forget all (every cookie, site's storage, the cache, history, tabs and their pictures); its header: the host, secure or not, trackers kept away); the page's own things (Open in an app, Send to Notes, Save as PDF) are in the address's hold, the site's (Desktop site, Hide something) in This site, find on the page, full-screen video, permissions through the pill |
| `Web.kt` | Each tab's WebView made the same way (`Web.make`: a `KiteWeb`, which notices a pull past the top only when the page didn't take it; its renderer important while on screen, waived out of sight; only the shown tab pre-rasters, `offscreenPreRaster`; trackers kept away told to the main thread at most once a frame; settings, `WebViewClient` and `WebChromeClient` talking to `WebHost`); `Web.apply` for what can change while open (text size, dark pages, desktop, third-party cookies, blocking), with This site's over Settings', applied again before going to another site; Desktop site (`Web.desktop`) is a computer's name and, from `onPageCommitVisible`, `WIDE`: a 1100 px viewport kept up as the page changes it, no touch points; a site's touch icon fetched (`TouchIcons`, same site only) for a sharp logo |
| `Reader.kt` | Reader view: `Reader.parse` (what reader.js found), `Reader.html` (Kite's own page of it: its fonts, the tab's colours, sizes); `ReaderScreen` (rises over the page; the dock: back, Read aloud with the phone's offline voice, a block lit as it's read, and text size) |
| `Sites.kt`, `SiteSheet.kt` | `Site` and `Sites`: what's remembered per site (text size, desktop, cookies, what it may use, what you hid), on the phone only; `Forget` (a site's cookies, storage and history); `Private`; `PageTidy` (cookie banners, ad leftovers, hidden things, the picker). `SiteSheet`: This site (text size, desktop, cookies, what it may use, Hide something (a sign-up bar, a chat bubble: hidden on every visit), what's hidden; held: forget it). `PeekSheet`: a held link's page in a sheet, Open as a tab |
| `Tabs.kt` | `Tab` (address, title, its WebView, picture, icon, progress, trackers kept away, opener, desktop, tint, private or a peek, when it was last seen and how far it was read) and `Tabs` (all, current, saved to `tabs.json` in the background, private tabs left out; a restored tab goes back down to where it was read). `Shots`: each tab's picture (the page at `SCALE`, 2.5 times smaller than the screen) kept as WebP in `files/shots` (named by `Tab.key`, written by the tabs' writer, never a private tab's or a peek's; gone as its tab closes, `prune`, and with Forget all; read back as RGB_565), so a tab not loaded since a restart still shows its page, sharp |
| `Bar.kt`, `TouchIcons.kt` | `AddressPill` (a lock or a warning, the site or what was searched, reload or stop (`endButton`; off on the tabs page), `LoadGlow` while loading; slide for the next tab, hold for the link; only a sideways slide is kept from the dock), `LoadGlow` (loading as light in glass: a mustard wash as far as it's come, its front breathing, a sheen gliding over; gradients moved by a matrix), `SiteTile` and `MarkArt` (a site's mark as Vault's glass: a logo with its own background fills the squircle, one with clear corners sits on its colour, no logo its letters; a shine and a rim), `ReadLine` (the fade the dock melts into); `TouchIcons` (a site's big icon, asked once, from the same site only, https, no redirects, 256 kB at most) |
| `NewTabPage.kt`, `Sky.kt` | A tab with no page (the stage reaches up under the status bar for it, `fitTop`, so the sky runs to the top of the screen; its words start below the bar): the hour's sky (`Sky`, from Chime's alarms room: dawn, day with clouds, dusk, night with stars and a crescent moon; off in Settings › Pages), a greeting, the trackers count, Carry on reading (the tab read part way down most lately, 3 days), favorites 4 across (hold: new tab, copy, take out); no search of its own: the dock's address is the one |
| `AddressScreen.kt` | Typing an address or a search, low in the dock: the page you're on (Copy, Share, Change), what you've been to lately; as you type, matching favorites and history, then "Search Bing for …" or "Go to …" nearest the field |
| `TabsScreen.kt`, `TabGrid.kt` | The tabs, come up out of the dock (glass over the browser: `reveal` from 0, the page as it was, to 1, frosting the browser; `settle`, never overshooting): `Morph` draws the dock itself, its glass stretching up and narrowing into the middle card and its buttons (`dockPicture`) shrinking with it and fading, clearing to show its page (Back shrinks it into the dock again); a tab picked grows its card into the page (`open`, `grow`, eased, no overshoot: fitting the width as it goes, the tabs page fading from round it; a loaded tab's card is the page itself, live and whole, drawn from the browser's own sharp picture (`Screen.sharpPicture`), and everything behind stays soft until it fills the screen, `landed`: then the blur goes in the same frame and the dock fades in, `liftBack`; a tab not loaded since a restart grows as its picture, fading into the page). Pulling the middle card down follows the finger (`pullStart`, `zoomAt`, `pullEnd`: its page goes under at once; let go past a quarter or moving down it carries on at the finger's speed, else it eases back). A pinch in (or more › See them all at once) zooms out into `TabGrid` (`toGrid`, `gridAt`: every card starts where it would be if the grid were as big as the middle card; two across, big, the newest by the thumb, scrolled and flung on one canvas; tap to go, swipe a card sideways to close it, the rest gliding into place; it fades under the dock and at the top); spread (on a card: that one comes to the middle, `focus`), Back or the dock's back return to the carousel. `CardArt` draws a card the same everywhere: its page, its `Shots` picture, or its site's `MarkArt` tile and name on its colour. The page you're on stays behind, soft and dimmed (`Behind`), and the tabs ride a carousel low on the screen (`TabRide`, one canvas: the middle card big, lit if it's the tab you're on; slide sideways (halfway between, two cards stand a little further apart, so neither jumps in front of the other), tap the middle to go, a side one to bring it in, flick the middle one up to close it (it shrinks and fades as it rises, never cut off: the page's views don't clip it; closed once out of sight, and the cards after it slide over, `gap`), with the pill; the name under it is one line, so nothing jumps as you slide). Tabs untouched a week (`Tabs.old`) fold into a pile at its start by themselves; the pile opens `TidyScreen` (one card at a time: Keep, which counts as looked at, or Close; swipe or the dock's buttons; Undo). A tab making sound (its page asked, `SOUND`) sits under the carousel, nearest the thumb, with pause and mute; swiped sideways it goes (`SwipeAway`). Tabs or Private (each its own carousel; private ones closed and forgotten together with a hold) under it. A tap on the soft page above the tabs goes back to it. The cards are Small, Big or Biggest (Settings › Look › Tab cards, `TabRide.size`). The dock: back, the address of the tab you're on (tap: back to the page and typing), + (a private one on the Private side; held: New tab or New private tab), more (New private tab, Tidy, See them all at once, Close every tab) |
| `ListsScreen.kt` | Favorites, or history by day (today lowest); search in the dock; a cross takes one out (undo); history's bin clears the last hour, today or everything (undo) |
| `Address.kt`, `Trackers.kt` | `Engines` (Bing, Google, DuckDuckGo, Brave, Ecosia, Startpage), `Address` (what's typed, hosts, sites, what the pill shows, names, initials; tested in `AddressTest`); tracker matching (`Trackers.Rules`, tested in `TrackersTest`) |
| `Store.kt` | Favorites (in memory too) and history in SQLite (`kite.db`), one writer and one reader thread; history older than Settings keeps is forgotten at start |
| `DemoPages.kt` | Screenshots only: made-up favorites, history and pages |
| `SettingsScreen.kt` | Settings as in the siblings: the hub (trackers kept away and Updates as cards, Make Kite your browser via `Default` (the browser role) until it is, a glass tile per page, `SettingsIndex` search in the dock) and `SettingsPageScreen` per `SettingsPage` (Search, Privacy, Pages, Look, Feel, Updates, Help) |
| `Words.kt` | `fold`, counts, times of day, `Help.GESTURES` (Settings › Help: add new gestures there) |
| `Updater.kt` | Notes' own updater, pointed at this repo |
| `Theme.kt`, `Ui.kt`, `Motion.kt`, `Spring.kt`, `Sheet.kt`, `Glyphs.kt`, `UndoPill.kt`, `Bits.kt`, `Smoothness.kt` | The house kit, from Chime: Bloom's palette (or the wallpaper's), fonts, `Glass`, `Lens`, `Page` (frosted dock, pull down to rest lower), `SpringScroll`, `Sheet`, `HoldPill`, `MenuPop` (with `Hold.attach`, a `header` view on top, tiles across the top), `Press`, `RoundButton`, `PillRow`, the undo pill, `EmptyMark`, the smoothness meter. Kite's own glyphs: FORWARD, RELOAD, SHIELD, TABS |

## Kotlin traps (each one broke Bloom at least once)

- In a class with `init {}`, properties declared below the block are still null/0 while it runs. Declare above.
- Two properties that refer to each other need explicit types ("recursive problem").
- `super.x()` inside a lambda: wrap it in a private method.
- An EditText reports its selection while it's still being built: listeners are set after.
- `ViewPropertyAnimator` keeps `startDelay`: always `setStartDelay(0)`. A replaced animation never runs `withEndAction`.
- Inside `Glass(...).apply { }` (any Drawable), a bare name can be the Drawable's own (`current` is `getCurrent()`).
- Back needs `android:enableOnBackInvokedCallback="true"` (it's set).
