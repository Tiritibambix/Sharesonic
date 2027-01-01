# Sharesonic

## Project Overview

Sharesonic is an Android music client for **Velvet** (https://github.com/aroundmyroom/Velvet).

The goal is an app that does a handful of things well:

* Open on a Home screen: the folders in a row, then Velvet's Home shelves (see Key Screens, item 14)
* Browse music by real filesystem folder structure via Velvet's native API
* Shuffle play on a folder or the entire library
* Auto-DJ: continuous smart queue with client-side soft-scoring — similar artists (ListenBrainz / TIDAL / Last.fm, chosen server-side), BPM continuity, harmonic mixing (Camelot wheel), genre, year/era, artist cooldown, plus track-length window, keyword filter and crossfade
* Generate a public share link for any track — or for the entire current queue in one tap
* Rate tracks 0–5 stars from Now Playing, with an explicit way to clear back to "unrated"
* Manage playlists (create, rename, delete; add/remove tracks; play all / shuffle)
* Persistent mini player during navigation
* Home-screen widget: transport, rating, Auto-DJ and repeat, in the app's theme, working with the app closed (see [Home-screen widget](#home-screen-widget))
* Repeat (queue or track) and shuffle in the player
* Sleep timer (pause after a chosen duration)
* Lyrics viewer for the current track
* Native Android per-band equalizer
* Optional resume when the Bluetooth device that paused the music comes back
* Listening statistics: time listened, favourite artists and songs, plays by hour and by weekday
* Hamburger navigation drawer (Server, Auto-DJ, Equalizer, Themes, Language, Public Links, Statistics) reachable from anywhere, with Search and Playlists always pinned in the top bar
* 12-language UI (en, nl, de, fr, es, it, pt, pl, ru, zh, ja, ko) with an in-app picker + a "System default" row

## Core Requirements

### Must Have

* Folder-based browsing as the primary navigation mode using Velvet's native `/api/v1/file-explorer` endpoint (not the Subsonic API — Subsonic on Velvet returns tag-based artist/album views, not real folders)
* Shuffle play on any folder or on the full library
* Auto-DJ: when enabled, the queue never stops — the app fetches a broad candidate batch and scores every one client-side (similar artists via the server-chosen source (ListenBrainz / TIDAL / Last.fm), BPM continuity, harmonic key, genre, year/era, artist diversity), with a track-length window, keyword filter and optional crossfade as extra filters
* Share link generation: tap a track → generate a `server/shared/XXXXXXXXXX` public URL via the Velvet native share API → Android share sheet opens with that URL ready to send
* Share queue: from the queue view, generate a single public link covering every track currently queued (same native share endpoint, fed the queue's filepaths); Subsonic-search-origin tracks are skipped since they aren't shareable through it
* Star ratings: rate the current track 0–5 stars from Now Playing (synced to Velvet's native 0–10 half-star scale); tapping the active star — or an explicit always-visible clear button — resets it back to "unrated", mirroring the Auto-DJ "minimum rating" picker's affordance
* Settings reachable via a hamburger navigation drawer containing **Server**, **Auto-DJ**, **Equalizer**, **Themes**, **Language**, **Public Links** and **Statistics**; the hamburger glyph stays in the top-left of every drawer destination so users can tap back out; Search and Playlists icons remain pinned top-right in the Folder Browser at all times
* Language picker (drawer + Settings hub) covering 12 UI languages (matches Velvet's set: en/nl/de/fr/es/it/pt/pl/ru/zh/ja/ko) plus "System default" — the selected BCP-47 tag is persisted in DataStore and applied by `MainActivity.attachBaseContext` (Configuration.setLocale + createConfigurationContext) so every `stringResource` resolves through the wrapped context; changing the language triggers `activity.recreate()`. Playback (PlaybackService) is unaffected — its media notification follows the system locale as expected. Auto-DJ, ViewModel/data-layer error messages and other strings outside `@Composable` context are still English (a known follow-up)
* Sleep timer, lyrics and full track-info dialog reachable from the Now Playing "⋮ More" bottom sheet
* Equalizer: native Android per-band effect attached to the ExoPlayer audio session, with persistent on/off + per-band gains
* In-app crash reporter: any uncaught exception is logged and shown in a copyable dialog on the next launch — no adb needed to diagnose crashes
* Automatic playlists (Velvet's "smart playlists"): saved rules (genres, years, minimum rating, artist, already played or not) whose songs are looked up again on every opening
* Playlist management: create, rename, delete playlists; add/remove tracks; play all / shuffle; add from browser (swipe right opens a frosted-glass picker with inline "New playlist" creation) or from Now Playing; **save the entire current queue as a new playlist** from the queue view's top bar
* Persistent mini player bar during navigation: thumbnail, title/artist, skip/play-pause controls, live progress strip; folds away on the Now Playing screen
* Tapping the playback media-style notification brings the app to the foreground straight into Now Playing. Every player item is built with `MediaMetadata` (title / artist / album / artwork URI) — `PlayerViewModel.mediaItem()` and the service's Auto-DJ append path. Bare `MediaItem.fromUri` left the notification relying on tags ExoPlayer might parse from the stream, so it often showed "Sharesonic is running" instead of the track
* Queue management: swipe left in browser to add to queue; a song's long-press / `⋮` menu also has **Play next** (`PlayerViewModel.playNext`: right after the current track); in the queue view, swipe right → add that track to a playlist (incl. the current track) and swipe left → remove from queue, with an **Undo** for 8 s
* Offline-safe: graceful error handling when the server is unreachable

### Must Not Have

* Video support
* Podcast support
* Tag-based browsing as primary mode
* Any telemetry or analytics

## Design

### Visual Direction

* Jetpack Compose UI
* Material You (Material 3)
* 6 built-in themes: **Velvet** (default deep purple), **Dark**, **Light**, **High-Contrast (AAA)** (pure black bg, white/yellow), **Colourblind-safe** (blue/orange, no red/green reliance), **Legacy** (neutral dark greys with amber accent). The first five mirror Velvet's CSS; Legacy is a nostalgic palette. The system bar icons follow the app's theme, not the phone's dark mode (`ui/theme/SystemBars.kt`, bottom sheets included)
* Runtime accent-color override: preset swatches + HSV picker + a **Dynamic** mode that follows the current track's artwork (the same `rememberAmbientColor` vibrant seed as the Now Playing fireflies/halo) (`AccentColorSheet`), persisted in DataStore, applied via `ColorScheme.withAccent()` (`AccentOverride.kt`). Dynamic mode is resolved at the theme scope in `MainActivity` and animates `primary` app-wide on each track change, falling back to `AppTheme.defaultPrimary()` when the art yields no usable seed
* 4-tier text ink hierarchy (`TextInks.kt`): `textPrimary`, `textSecondary`, `textTertiary`, `textDim` + 2 border tiers (`borderSoft`, `borderStrong`) — provided per-theme via `CompositionLocal`
* OKLCH perceptual ambient halo on Now Playing: dominant/vibrant colour extracted from artwork pixels (`AmbientEngine.kt`), rendered as a `Brush.radialGradient` with WCAG contrast floor
* Floating firefly particles behind Now Playing content (`FloatingParticles.kt`): Lissajous drift, sinusoidal twinkle, tinted from the ambient seed (falls back to `MaterialTheme.colorScheme.primary` on grayscale / no-art). `baseAlpha` range is `0.42-0.80`, gradient has a 4-stop hot core (peak alpha × 1.15 clamped, then falling off) so each particle reads as a real "spark" without ever going solid enough to occlude overlapping text. The animation clock runs only while the player sheet is showing (`PlayerPanelState.isSheetVisible`): collapsed, the screen stays composed, and an endless animation there drains the battery
* No-artwork placeholder — `ui/player/PlaceholderArt.kt` `NoArtworkThumb`: a small static waveform silhouette seeded from `song.id` (invented, unlike the seek bar's), drawn in `primary @ 65 %` alpha over a `surfaceVariant @ 35 %` background. Translucent tile so the Now Playing halo + lucioles bleed through; on the mini bar and folder rows it blends into the surrounding surface. Used at the three sites where a cover would otherwise be missing (Now Playing full-screen, MiniPlayerBar, FolderBrowser file rows). No colour derived from the track
* Blur-based glow on the played portion of the waveform seek bar and radial glow behind the play/pause button
* Compact TopAppBar (40 dp `expandedHeight`) on all screens: `IconButton` touch targets reduced to 36 dp, icon glyphs to 20 dp, title uses `titleSmall`. FolderBrowser and settings screens use semi-transparent surface (85 %/95 % alpha); Now Playing uses translucent surface (35 %/50 % alpha) so the ambient gradient bleeds through behind the bar
* Frosted-glass effects: navigation drawer, track-info dialog, playlist picker, long-press context menu and the share-expiry prompt all blur the content behind them (`Modifier.blur`, API 31+) with a dark scrim + `Surface` card (rounded 20 dp, primary-tinted border). The reusable pieces live in `ui/components/FrostedModals.kt` (`FrostedOverlay`, `FrostedCard`, `FrostedPlaylistPicker`, `FrostedShareExpiryDialog`, `FrostedTextPromptDialog`, `FrostedConfirmDialog`, `FrostedSongContextMenu`) and are shared by Folder Browser, Search results, Now Playing and every Playlist screen so their share / add-to-playlist / save-queue / delete-confirm / rename / add-songs / long-press modals behave and look identical (including inline "New playlist" creation)
* App icon "Halo": adaptive icon with a violet→blue gradient background (`ic_launcher_background.xml`) and a white play triangle inside a 32-bar waveform ring (`ic_launcher_foreground.xml`, bar geometry formula in its header comment). The foreground is white-with-alpha only, so it doubles as the `<monochrome>` layer for Android 13+ themed icons. Android TV uses `drawable-xhdpi/tv_banner.png` (mark + "Sharesonic" wordmark, `android:banner`). `docs/sharesonic_icon.svg` is the same design for the README
* Clean and content-focused: the folder tree and the player are the stars, not the UI chrome
* No bottom navigation clutter — keep it simple

### Key Screens

1. **Navigation drawer** — hamburger menu opening a frosted-glass sheet sized to ~80% of the screen width (`Modifier.width(maxWidth * 0.8f)` + `Modifier.blur()` on the content behind it via `animateDpAsState`), so a blurred sliver of the browser stays visible and tappable on the right — making the swipe-to-dismiss gesture obvious without anyone having to discover it. Lists **Server**, **Auto-DJ**, **Equalizer**, **Themes**, **Language**, **Public Links**, **Statistics**; each destination keeps the hamburger glyph as its `navigationIcon` so tapping it again exits straight back out
2. **Server / Auto-DJ / Equalizer / Themes / Public Links settings** — each is its own screen reachable only via the drawer; Server holds the Velvet URL, username, password and connection test. The Equalizer screen exposes an on/off toggle, per-band gain sliders and a "reset to flat" action (see [Equalizer](#equalizer) below); above them, the **Bluetooth resume** switch (see [Bluetooth resume](#bluetooth-resume)), hence its title "Equalizer and Bluetooth". The Themes screen (`ThemeSettingsScreen.kt`) shows 6 tappable theme rows (colour-dot previews + radio buttons) plus an accent-color row that opens `AccentColorSheet` — 5 curated preset swatches + a "Theme default" reset chip + an HSV picker (three `GradientBar`s: hue / saturation / value). Every settings screen passes `miniPlayerVisible` so its scrollable content clears the collapsed mini bar
3. **Folder Browser** — real filesystem tree via native API; swipe right → add to playlist (frosted-glass picker with inline "New playlist" create + existing playlists), swipe left → add to queue; long press → frosted-glass context menu (Material icons, left-aligned labels: Play, Play next, Add to queue, Add to playlist, Play all + Shuffle (folders), Share); alphabetical letter strip, in lists of folders only; Search and Playlists icons are pinned in the top-right of the `TopAppBar` at all times (not folded into the drawer); Home icon in the top bar jumps back to the Home screen in one tap (pops the whole browser stack). Play/Shuffle FABs use explicit `containerColor = primary` to stay vivid when an accent override is active. **A list of tracks** (`ui/browser/AlbumFolder.kt`, `isTrackList`: a folder with only tracks, or an album with fewer sub-folders than tracks) has a header with **Play** and **Shuffle** instead of the FABs (and of the TV top-bar icons; TV focus starts on Play), sub-folders last and no letters. When the tracks are one album (`albumOf`: one shared album tag, or no tag and no differing covers) the header also shows the cover, artist, year, song count and total length, and the rows show the track number instead of the cover (`2-5` with several discs), plus the artist when it differs. A fully numbered album is sorted by disc and track number (`inDisplayOrder`), else the server's file-name order is kept. Loose tracks keep their own covers
4. **Now Playing** — non-scrolling full-screen player reached by dragging up the mini player (`PlayerPanel.kt`, `Animatable<Float>` 0..1, replaces the old `Screen.NowPlaying` route): an OKLCH radial ambient halo seeded from the artwork's vibrant pixels (`AmbientEngine.kt` + `AmbientColor.kt`, Crossfade 700 ms), floating firefly particles (`FloatingParticles.kt`, 22 dots, Lissajous drift), the cover art centred in a flexible (`weight(1f)`) area sized by `BoxWithConstraints` so the layout fits any screen without ever scrolling (everything below it must keep the same height for every track, or the cover changes size: on phone the title is one line, scrolling when it is long), title/artist/album, format/bitrate + star-rating row, generously spaced playback controls with a radial primary-colour glow behind the play/pause button (`drawBehind` + `Brush.radialGradient`), a 112-bar waveform seek bar (`WaveformSeekBar`, Canvas of vertical bars showing the track's real loudness, see [Waveform](#waveform); tap or drag to seek) with a blur-based glow on the played portion (sibling Canvas drawing the same bars at alpha 0.85 + `Modifier.blur(8.dp)`), a Share / Playlist action row (both open the shared frosted-glass modals — `FrostedShareExpiryDialog` and `FrostedPlaylistPicker` with inline "New playlist" create — hoisted to `NowPlayingScreen` so the whole Scaffold blurs behind them), and a "⋮ More" button opening a Material 3 `ModalBottomSheet` (`MoreActionsSheet`) with entries for **Go to album / folder** (collapses the player and opens the track's parent directory in the browser), **Sleep timer**, **Lyrics** and **Track info** (track info opens over a frosted-glass backdrop). Translucent TopAppBar (surface @ 35 % alpha) lets the ambient gradient bleed through; on the **Queue** page it fades to a near-opaque surface (92 % alpha) once the list is scrolled, so rows passing under the bar stay readable. **Dragging the cover sideways changes track** (`NowPlayingCover.kt` + `TrackSwipe.kt`, phone only: left = next, right = previous, the neighbouring cover follows the finger); swiping left anywhere else opens the queue view. **Shuffle** and **repeat** sit at either end of the controls (see [Repeat and shuffle](#repeat-and-shuffle)). A song Auto-DJ picked has a pill on its cover with the main reason (`DjBadge.kt`, see [Why a song was picked](#why-a-song-was-picked)); all of them are in the track info
5. **Queue** — scrollable queue, each row with its cover (`QueueCover.kt`; the current track's is dimmed under three bars that move while it plays and the player is open), tap to jump; **drag-to-reorder** (phone: long-press the `DragHandle` and drag — rows use a local order keyed by original index during the drag, then one `PlayerViewModel.moveQueueItem` → `MediaController.moveMediaItem` on drop, keeping `queueIndex` on the playing track; TV: `↑`/`↓` arrows); **swipe right → add to playlist** (opens the same shared `FrostedPlaylistPicker` as everywhere else, targeting that queued row — works on the currently-playing track too), **swipe left → remove from queue** (disabled on the current track), then an **Undo** bar for `UNDO_MS` (`PlayerState.removedTrack` → `undoRemove` puts the last removed track back where it was; bottom of the page on phone, in place of the removed row on TV); two top-bar icons visible only here — **Save queue as playlist** (opens the shared `FrostedTextPromptDialog` to name a new playlist, then bulk-saves every native queue track via `PlayerViewModel.saveQueueAsPlaylist` → `VelvetRepository.createPlaylistWithSongs`, one `create` + one `save` call) and **Share queue** (one public link for the whole queue). The shared queue `LazyListState` is hoisted to `NowPlayingScreen` so the top bar can react to its scroll position (see item 4). Because the right-swipe is now consumed by add-to-playlist, returning to Now Playing is done via the **hierarchical Back** (see item 6) or the top-bar dots/label toggle. A row's swipe is always a trigger (`confirmValueChange` returns false), never a resting state: a duplicate track inherits the slot of the row that was removed. A song Auto-DJ picked has a third line saying why
6. **Mini player / Player panel** — `PlayerPanel.kt` is a unified overlay drawn on top of the nav host: at `t=0` it shows a persistent mini bar (thumbnail, title/artist, skip/play-pause, Auto-DJ toggle, live progress strip); dragging up (or tapping) expands it to the full Now Playing screen at `t=1`. The mini bar fades out by `t=0.4`, the full sheet fades in from `t=0.1`. Snap threshold 50%, velocity 300 dp/s. No grab handle pill — the drag gesture is on the whole sheet and the back arrow handles dismissal. The Now Playing ⇆ Queue `PagerState` is owned here (not in `NowPlayingScreen`) so the single `BackHandler` is **hierarchical**: from the Queue page, both system Back and the top-bar back arrow step back to Now Playing first; only from Now Playing does Back collapse the whole panel. **Dragging the bar sideways changes track** on phone (`Modifier.trackSwipe`, shared with the large cover; only the thumbnail and titles move). **A long press on the Auto-DJ button** (bar, top bar, TV page) opens `AutoDjQuickSheet` (`ui/autodj/`): on/off, similar artists, tempo, key, minimum rating, crossfade, and a link to the full settings. It is hosted by `PlayerPanel`, so there is only one
7. **Playlists** — list of playlists with real track counts; long-press (or `⋮` on TV) opens a `DropdownMenu` with **Rename / Share / Delete**. Create / rename / delete open frosted-glass modals (`FrostedTextPromptDialog` + `FrostedConfirmDialog`) with the Scaffold blurring behind them; Share reuses the `FrostedShareExpiryDialog` and pipes into the same `ShareConfirm` route as folder / queue shares (`VelvetRepository.sharePlaylist` loads entries → delegates to `shareFilepaths`)
   **Automatic playlists** come first in the list, with a sparkle icon and their rules as subtitle; `+` offers a plain or an automatic one (`NewPlaylistMenu`), and their menu has **Edit rules** in place of Rename. `SmartPlaylistEditScreen` holds the rules, with the number of matching songs following each change; genres are picked in a searchable list with "select all" for what the search found ("reggae" also finds Roots Reggae). Rules only the web player can set (starred, libraries, minimum play count) are kept as they are. The songs show in `ui/search/SongListScreen.kt`, the list shared with the artist pages
8. **Playlist detail** — track list; two regular `FloatingActionButton`s (Play All + Shuffle, matching FolderBrowser's FABs in lists of folders); swipe to remove on phone (`✕` button on TV); **drag-to-reorder on phone** — a `DragHandle` icon per row responds to `detectDragGesturesAfterLongPress`, the dragged row lifts on `zIndex(1f)` + `graphicsLayer.translationY` and follows the finger, entries are swapped in the ViewModel whenever the drag centre crosses a neighbour with an offset-compensation step so the follow stays smooth; **TV keeps a compact `↑` / `↓` arrow pair** per row (no drag on a remote). The `LazyListState` and drag state are hoisted at the screen composable so they survive Loading↔Ready transitions, and `PlaylistDetailViewModel.load()` skips the Loading transition when we already have data (both prevent the "flash to top" on reorder commit). Rename and Add songs open frosted-glass modals (`FrostedTextPromptDialog` for rename; a bespoke `FrostedCard` with search field + result list for add-songs) with the Scaffold blurring behind them. Backing methods: `moveEntry(from, to)` / `commitReorder()` / `reorderPlaylist(token, name, filepaths)` (single atomic `savePlaylist` call). Adding or removing a song is a single `add-song` / `remove-song` call, never followed by a load + `save`: rewriting the list loses a song when two adds overlap and changes every entry ID. Every change shows at once and goes through `PlaylistDetailViewModel.submit`, which sends them one at a time, even if the screen is closed, and reads the list again after the last one. The entry IDs on screen are wrong between a `save` and that reading (`idsOutdated`): a removal then saves the whole list instead
9. **Search** — pill-shaped Material You search field living in the screen body (not the `TopAppBar` title slot, which clipped it); auto-focuses on entry. A **category chip row** (All · Songs · Folders · Artists · Albums, with counts), mirroring the Velvet webapp's search tabs, filters the results; it only appears when 2+ categories matched, and the choice lives in `SearchViewModel.tab` so it survives an artist drill-down. Filename-only matches (`files`) are folded into Songs, de-duplicated, like the webapp. Results (from the native `/api/v1/db/search`) are grouped into four sections, mirroring the Velvet webapp: **Folders** (real on-disk folders whose name matched — tapping navigates straight to the server-provided `browse_path`, no path guessing), **Artists**, **Albums** and **Songs**. Tapping an **Artist** opens a track list of that artist's own songs (via `artist-folder-songs`, matched on the exact tag incl. featuring/variant spellings) — like the webapp's artist profile — rather than trying to resolve the artist to a single folder. Tapping an **Album** navigates to its folder; tapping a **Song** plays it. Song rows (both in the main search results and in `ArtistResultsScreen`) also support the same **add-to-queue / add-to-playlist** flow as the folder browser: swipe on phone (left → queue, right → context menu) or `⋮` on TV opens the shared `FrostedSongContextMenu` (Play / Play next / Add to queue / Add to playlist), and add-to-playlist reuses `FrostedPlaylistPicker`. Every row has a picture: what search returns without one is looked up while it shows by `CoverFinder` (see [On-demand art](#on-demand-art))
10. **Share confirmation** — shows the generated link with a copy + send button
11. **Track info dialog** — opened from the ⋮ More sheet, rendered as a solid `Surface` (rounded 20 dp, theme `surface` colour, primary-tinted border) over a frosted-glass backdrop (`Modifier.blur(18.dp)` on the Scaffold when open, dark scrim between). Key/value metadata grid (title, artist, album, year, track, genres, BPM, key, duration, format, live bitrate, sample rate, channels, rating) with the full file path in a monospace card — selectable — at the bottom. Missing fields (typical of songs queued from search) are fetched fresh from `/api/v1/db/metadata` when the dialog opens
12. **Sleep timer sheet** — opened from the ⋮ More sheet. Presets 15/30/45/60/90 min + custom, "cancel timer" when active. Hooked into the existing 500 ms position-polling loop in `PlayerViewModel`; the remaining time is exposed in `PlayerState.sleepRemainingMs` and the ⋮ icon is tinted with the accent colour while a timer is armed
13. **Lyrics sheet** — opened from the ⋮ More sheet. Fetches lyrics for the current track via `/api/v1/lyrics` (server already parses synced/plain lines — no client-side LRC stripping). Timed lyrics follow the song (lit line kept in the middle, position read every 100 ms from the controller, scrolling by hand suspends it for 4 s) and tapping a line plays from it; TV: the block is one focus stop, Up / Down pick a line, OK plays from it. The sheet refetches when the track changes. Loading / plain text / "No lyrics found" / error states
14. **Home** (`ui/home/`) — the start destination once a server is configured (`Screen.Home`); Back exits the app. Top to bottom: **folder row** (small icon + name tiles, scrolls sideways and away with the page; with a single library its sub-folders are shown instead, `HomeViewModel.setRoots`; the row's title opens the full browser), greeting + listening counters, **Auto-DJ card** ("More like *song*": the current track, else the last one played; a start button while Auto-DJ is off, `PlayerViewModel.startAutoDjFrom`), then Velvet's shelves: Recently added (album folders), Continue listening (one song per album), Yesterday, the same day last week / month / year, Nostalgia (most played, over 10 years old), Current favourites, or a single Most played when neither half has 3 songs. **Your mixes** (cards on a pile, `HomeMixes.kt`) come after Continue listening and **Never-played gems** after the past days, see [Home mixes](#home-mixes). An empty shelf is not shown. **Tapping a song plays it, tapping an album opens its folder**; the shelves scroll sideways, so queue / playlist are in the long-press menu (hold OK or Menu on TV, `tvPressKeys`) instead of swipes. Shelves reload when the screen shows and is over a minute old, or when the page is pulled down (phone; `HomeViewModel.pullRefresh`, which also renews the mixes and gems). The library roots and folder actions (play all, shuffle, share) come from a root `FolderBrowserViewModel`. The drawer is `ui/components/AppDrawer.kt`, shared with the Folder Browser. The top bar also has a whole-library shuffle

15. **Statistics** (`ui/stats/`) — drawer entry. Week / Month / Year chips, arrows to go back in time, then: time listened, plays, different songs, songs never played before; two single-colour bar charts (plays by hour, by weekday; tap a bar to read it, the highest one by default); the 10 most played artists and songs. Tapping an artist opens `ArtistResultsScreen` through its own route (`Screen.StatsArtist`, fed by `StatsViewModel`), tapping a song plays it. The charts come before the lists because on TV nothing after the last focusable row could be scrolled to

## Technical Stack

* Language: Kotlin
* UI: Jetpack Compose + Material 3
* Architecture: MVVM with ViewModel + StateFlow
* Network: Retrofit + OkHttp (Velvet native API for everything, **including search** via `/api/v1/db/search`). The Subsonic compatibility layer is now only a legacy fallback for scrobbling/sharing numeric-ID songs — which native search no longer produces, so it is effectively dormant
* Local storage: DataStore for settings (stores URL, username, password, JWT token)
* Min SDK: 26 (Android 8.0)
* Target SDK: latest stable

## Navigation

Compose Navigation. Path arguments (playlist name, folder name, artist name) are **percent-encoded via `android.net.Uri.encode`** in `Screen.urlEncode`, NOT `java.net.URLEncoder`. URLEncoder is form-encoding (space → `+`, `+` → `%2B`), and Nav Compose runs `Uri.decode` on the extracted argument itself — running an additional `URLDecoder.decode` on top would turn every literal `+` in a name into a space (a real bug: a playlist named `Luana 3***+` was received as `Luana 3*** `, breaking every subsequent `/playlist/load`). Screen composables must therefore consume the argument as-is from the bundle, no second decode step.

Buttons of a screen navigate with `navController.open(backStackEntry, route)` and `navController.back(backStackEntry)`
(`AppNavGraph.kt`), which do nothing once that screen is no longer in front: it still takes taps while it slides out,
so a double tap opened a page twice or went back past Home to an empty screen.

## Android TV adaptations

`utils/TvHelper.kt` — `LocalIsTV` CompositionLocal provided at the root of the tree in `MainActivity`; `Context.isTV()` checks `FEATURE_LEANBACK` (the documented check) with a `UiModeManager` fallback. **Rule: every TV change is behind `isTV` and the phone path stays byte-for-byte what it was** — the helpers in `utils/TvFocus.kt` take `isTV` and return the receiver unchanged when it's false (no `composed {}` on phone).

Compose facts the TV code relies on (Compose UI/Foundation 1.7.0, Material3 1.3.0 — verified in the androidx sources):
* **2D focus search only looks among the focused node's siblings, never its children.** A focusable inside a focusable (an icon button inside a `clickable` row, anything inside a `clickable` scrim/card, a `SelectionContainer` around focusable text) is unreachable with the D-pad. On TV the container is never clickable: rows split into a clickable main area (`weight(1f)`) + sibling buttons; overlays drop their click-catching scrim/card.
* `Slider` (M3 1.3.0) takes focus but ignores arrow keys → `tvSliderKeys`. A button that disables itself or disappears while focused drops focus for the whole window → on TV such buttons stay enabled and no-op at their limits (prev/next, clear rating, steppers, Test, share spinners inside the button).
* Overlays drawn in the same window (frosted modals, browser context menu, track info, TV drawer) don't contain focus by themselves → `tvFocusTrap` (`focusProperties { exit = Cancel }` + `focusGroup`) + `TvInitialFocus`, Back closes them.

Helpers (`utils/TvFocus.kt`): `tvFocusRing` (2 dp accent outline + wash + small zoom, per the Google TV focus system — the M3 10 % state layer is invisible from a sofa), `tvFocusTrap`, `tvBlockFocusEntry` (`enter = Cancel`), `TvInitialFocus`, `TvRefocusAfter` (focus back on the opener when an overlay closes), `tvSliderKeys`, `tvScrollKeys` (focusable text block scrolled by ↑/↓: lyrics, track info, crash trace), `tvTextFieldKeys` + `tvKeyboardOptions` (↑/↓ always leave a field — Compose ignores HDMI-CEC remotes there — OK opens the keyboard, no keyboard on mere focus), `rememberTvListFocus` / `TvListFocusEffect` (first row focused on entry, the opened row again on Back, a re-created row refocused after an edit), `TvSafeHorizontal/Vertical` (48 / 27 dp overscan margins, TV-OV).

Per area:
* **Player panel:** collapsed, the Now Playing sheet is only offset + transparent, so its focus entry is blocked (`progress == 0`); fully open, the NavHost behind is blocked (`isFullyExpanded`). Opening lands on the Now Playing page with play/pause focused; Back / the arrow collapse to the mini bar; `collapseForNavigation()` (go to folder, share) leaves the focus to the destination. Starting playback no longer steals focus.
* **Now Playing:** two-column layout on TV (cover left, controls right — stacked, the cover was ~14 dp tall on 960×540 dp); the page blocks are private composables shared verbatim with the phone column. Tabs in the top bar (`userScrollEnabled = !isTV`), Auto-DJ + More duplicated in the page, no swipe hint. Queue rows are keyed by position (no drag on TV) and `↑ ↓ + ✕` move the focus with the edit. Sheets open fully (`skipPartiallyExpanded = isTV`) with a focused first item.
* **Browser / Search / Playlists:** `⋮` next to a clickable main area; TV drawer traps focus, Back closes it, focus returns to ☰; Search refocuses its field on first entry only; Playlists get "New playlist" in the top bar (FAB hidden); playlist detail keys rows by position on TV so `↑ / ↓` keep focus, `✕` asks for confirmation.
* **Settings:** radio rows are a single focus stop (radio `onClick = null` on TV); accent bars save on key-up, hue stops at 359°.
* **Sharing:** TVs have no share target and must not open a browser (TV-WB): `ShareConfirmScreen` shows the link + a QR code (`ui/components/QrCode.kt`, zxing core, local), "Send" only if an app can receive it (`<queries>` for `ACTION_SEND`); Public Links shows a QR instead of "Open".
* **Launcher:** `android:banner="@mipmap/tv_banner"` — 320×180 px in `mipmap-xhdpi` (+ xxhdpi / xxxhdpi), per the TV banner guidelines.
* Media keys need no code: unhandled `KEYCODE_MEDIA_*` go to the active session (`PhoneFallbackEventHandler`), which Media3 handles.

## Velvet Native API

Used for **folder browsing, audio streaming, and sharing**. Requires JWT bearer token authentication.

### Authentication

```
POST /api/v1/auth/login
Content-Type: application/json
{ "username": "...", "password": "..." }
→ { "token": "eyJ...", "vpaths": [...] }
```

All subsequent native API calls send the JWT as: `x-access-token: <token>`

The app also sends `Authorization: Bearer <token>` on every request (added by an OkHttp
interceptor) for reverse-proxy compatibility. The server accepts either header.

The token can also be passed as a query parameter: `?token=<jwt>`

### Cross-device sign-in (pairing)

Typing a password with a TV remote is miserable, so the server can hand a session
over instead. None of these need auth:

```
POST /api/v1/auth/pair/start              → { pairId, code, expiresInSec }
GET  /api/v1/auth/pair/status?pairId=     → { status: "pending" | "expired" }
                                          | { status: "approved", token, vpaths, username }
```

The six-character code (unambiguous alphabet, no `0/O/1/I`) is shown on this device
and approved from a device already signed in; it is single-use and expires after
5 minutes. The approved answer is served **once** — the server consumes the pairing
with it — so `SettingsViewModel.startPairing` persists the session as soon as it
arrives. The Server screen shows the code and polls every 2 s
(`PairingState`); it stops polling when the screen goes away. A paired session has a
token and **no password**, so `ServerSettings.isConfigured` accepts either.

### Cross-device session handoff

```
GET  /api/v1/user/settings → { prefs: {...}, queue: { queue[], idx, time, playing, savedAt } | null }
POST /api/v1/user/settings   { queue: {...} }        // merged server-side
```

Velvet stores each user's preferences **and** playback queue so a session can be
picked up on another device. Sharesonic reads and writes `queue`, plus the Auto-DJ
preferences when the user turned that on (see [Shared Auto-DJ settings](#shared-auto-dj-settings)).
The rest of `prefs` holds the web player's own settings (volume, theme, layout): never write it.

* `time` is in **seconds** (the web player stores audio time), the app's state is ms.
* `PlayerViewModel.syncQueueToServer` publishes on the same events as the local
  save, throttled to one request per `SERVER_SYNC_INTERVAL_MS` (30 s) while playing
  and always on pause/stop. It sends the **same `savedAt`** the local save used —
  a server copy even a few ms newer would look like another device's queue and
  offer the user their own session back on the next start.
* On startup `checkRemoteResume` offers the remote queue only when its `savedAt`
  beats the local one, nothing is playing, and it is not obviously our own write.
  It is an offer (`PlayerState.resumeOffer` → a `FrostedConfirmDialog`), never
  applied on its own. Accepting enriches the filepaths through one
  `/db/metadata/batch` call so the handed-over queue carries artwork and tags.

### Shared Auto-DJ settings

Switch at the top of the Auto-DJ screen (`SettingsRepository.autoDjSync`, off by default). On, the Auto-DJ
settings are the same here, in the web player and on the user's other Sharesonic devices. Off, they are this
device's own, and stay as they are at that moment.

* `data/AutoDjSync.kt` decides what to do, `data/settings/AutoDjServerPrefs.kt` translates. Both directions go
  through `user/settings`, `{ prefs: { key: string } }`, merged key by key by the server.
* The web player's keys: `dj_similar`, `dj_min_rating` (0-10), `dj_vpaths` (JSON list; an empty one is ignored
  there, so "all libraries" is spelled out), `dj_filter_on`, `dj_filter_words`, `crossfade`. `null` means the web
  player (before 0.10.18) switched it off, a missing key that the server never got it. It reads them when its page loads, when
  its tab comes back after 30 s, and every 2 minutes while paused. It ignores `null` there, so always send "0".
* Since Velvet 0.10.18 also `dj_bpm_cont`, `dj_bpm_tol` (1-20), `dj_harmonic`, `dj_genre_on`, `dj_genre_mode`,
  `dj_genre_list` (an entry `GROUP:<name>` is a whole group, kept as is and expanded for each pick with
  `GET /api/v1/db/genre-groups`), `dj_duration_on`, `dj_min_duration`, `dj_max_duration`, `dj_duration_unknown`.
  For these `null` means never set: what is here stays. `dj_bpm_base` has no equivalent here and is left alone.
* The artist cooldown goes under our own key `sharesonic_autodj` (JSON), for Sharesonic devices only. The Auto-DJ
  on/off state and "Report plays" are not shared.
* What a skip counts against (`dj_learn_skips`, `dj_learn_skip_songs` / `_artists` / `_genres`, on unless "0") is
  applied by the server for every player: `SkipLearning`, set at the top of `LearnedSkipsScreen` whether or not
  the switch above is on.
* The last change wins. One made here sets `SYNC_PENDING` until the server has it, so a change made offline is sent
  later instead of being replaced. Changes are read when the app or an Auto-DJ settings screen opens.
* Turning it on with different settings on each side asks which to keep (`FrostedChoiceDialog`).

### Token refresh

```
GET /api/v1/auth/refresh
x-access-token: <token>
→ { "token": "eyJ..." }
```

Called once on app boot (in `SettingsViewModel.init`) when a stored JWT exists.
On success the new token is persisted via `SettingsRepository.saveSession()`.
Silently ignored on failure.

### Session and HTTP client

Velvet tokens carry no expiry: the server refuses one (**401**) after a password change or
when its secret changes. `data/VelvetSession.kt` is the only place that obtains a token:

* `ensureToken(settings)` — the stored token, or a login when there is none. Every call site
  uses it; don't read `settings.jwtToken` directly to authenticate a call.
* `renewBlocking(url, refusedToken)` — after a 401. API calls go through `TokenAuthenticator`
  (`VelvetClient`), audio through `playback/VelvetDataSource.kt`, because queued tracks keep
  the token they were queued with in their URL. Both replay the request once. A token is
  only ever sent to the configured server, and refused credentials aren't retried for 60 s.
  A paired session has no password, so it cannot be renewed: the user pairs again.
* `SettingsRepository.saveSession(account, token)` writes only if the stored account is still
  that one. Saving another server, user or password drops the old token and libraries.

`VelvetClient` shares one `OkHttpClient` across all calls (connection reuse). The login that
renews a token uses a separate dispatcher: on the shared one, the calls waiting for the token
could hold every slot and deadlock it.

Covers are cached by URL **without** the token (`ui/common/CoverCache.kt`, installed by
`SharesonicApp.newImageLoader`): the token changes at every launch.

### File Explorer

```
POST /api/v1/file-explorer
x-access-token: <token>
Content-Type: application/json

{ "directory": "<path>", "sort": true, "pullMetadata": false }
```

* Root level: send `{ "directory": "" }` → `{ path: "/", directories: [{name}], files: [] }`
* Subfolders: `{ "directory": "/vpath/Artist" }` → `{ path, directories: [{name, path}], files: [{name, type, metadata?}] }`
* `directories` = folders to navigate into; `files` = audio files to play
* Filter files on `type` matching known audio extensions (mp3, flac, ogg, opus, m4a, aac, wav…)

#### pullMetadata response shape

When `pullMetadata: true`, each file entry gains a `metadata` object:

```json
{
  "name": "track.mp3",
  "type": "mp3",
  "metadata": {
    "filepath": "library/Artist/Album/track.mp3",
    "metadata": {
      "hash": "<file-content-hash>",
      "title": "Track Title",
      "artist": "Artist Name",
      "album": "Album Name",
      "album-art": "abc123.jpg"
    }
  }
}
```

**Important:** `metadata.metadata.hash` is the **audio file content hash** — it is NOT a Subsonic ID
and must not be passed to any Subsonic endpoint. The correct streaming identifier is `metadata.filepath`.

### Audio Streaming

```
GET /media/<filepath>?token=<jwt>
```

Where `filepath` = `metadata.filepath` from the file-explorer response (e.g. `library/Artist/Album/track.mp3`).
This is how the official Velvet webapp streams audio.

**Each path segment must be percent-encoded** (like the webapp's `encodeFp` / `encodeURIComponent`),
keeping `/` separators intact — `PlayerViewModel.streamUrl()` does this with `Uri.encode` per
segment. Escaping only `%`/`#`/`?` (the old behaviour) left spaces, `&`, `+` and accented
characters (é, è, à, ç…) literal in the URL, which **404'd playback** for those paths — pervasive
on non-ASCII libraries. This was a real bug.

### Album Art

```
GET /album-art/<filename>?token=<jwt>
```

Where `filename` = `metadata.metadata.album-art` from the file-explorer response.

### Home shelves

```
POST /api/v1/db/recent/added           { "limit": 300 }  → [{ filepath, metadata, ts }]   // ts = Unix seconds
POST /api/v1/db/stats/recently-played  { "limit": 60 }   → [{ filepath, metadata }]
POST /api/v1/db/stats/most-played      { "limit": 40 }   → [{ filepath, metadata }]
GET  /api/v1/db/home-summary           → { todayCount, weekCount, streak, sections: [{ key, songs }] }
```

* `sections` keys: `yesterday`, `lastWeekSameDay`, `lastMonthSameDay`, `lastYearSameDay`; each is
  absent until the history is long enough. The server counts days in **UTC**.
* `VelvetRepository.recentAlbums` groups files by folder like the web player: discs (`CD1`, `Disc 2`)
  merged, only the files of the folder's latest day counted as new.
* Covers use `/album-art/<file>?compress=m` (512 px at most; the server falls back to the original).
  `CoverCache` keeps the `compress` parameter in the cache key, only the token is dropped.

### Home mixes

The server has no such lists: `HomeMixer` builds them, each hidden under 8 songs, 50 songs at most.

| Mix | Made from |
|---|---|
| Around this time | `GET /api/v1/history?fromMs=&toMs=` over 60 days: songs listened to (to the end, or a minute) within 90 min of this time of day, the most frequent ones |
| Forgotten | `stats/most-played` (`play-count`, `last-played` in ms): 3 plays or more, none for 60 days |
| Because you listen to X | One of the 10 favourite artists at random → `lastfm/similar-artists` → `POST /api/v1/db/songs-by-artists { artists: [1-50], limit: 1-50 }` (random, 2 songs per artist). Two such mixes at most, none when the similar-artists source is off |

* Never-played gems: `smart-playlists/run` with `playedStatus: "never"`, sort `random`, one song per album.
* All of these are random, so `HomeViewModel.refreshPicks` renews them once an hour, not each time the
  screen shows, and on its own so that slow similar artists don't hold up the other shelves.
* Tapping a card opens its songs (`Screen.HomeMix`, read from the HomeViewModel of the Home entry); its
  pill, or a long press, plays them. The row has no item keys on purpose: a card arriving late would
  otherwise be inserted out of sight, before the one shown.

### Native Share

```
POST /api/v1/share
x-access-token: <token>
Content-Type: application/json

{ "playlist": ["library/Artist/Album/track.mp3"], "time": 14 }

→ { "playlistId": "XXXXXXXXXX", "expires": 1748000000, "playlist": [...], "user": "...", "token": "..." }
```

* `time` = number of **days** until expiry (omit for a permanent link). **Not** a Unix timestamp.
* `expires` in the response = Unix timestamp in seconds (or `null` for permanent links).

The public share URL is `<serverUrl>/shared/<playlistId>`.

**Sharing the queue** reuses this exact endpoint — `VelvetRepository.shareQueue()` /
`PlayerViewModel.shareQueue()` collect every queued song's filepath (`EntryDto.id`, skipping
any Subsonic numeric-ID entries from search results, which this endpoint can't share) and pass
them as the `playlist` array in a single request, producing one link for the whole queue.

### Native rate song

```
POST /api/v1/db/rate-song
x-access-token: <token>
Content-Type: application/json

{ "filepath": "library/Artist/Album/track.mp3", "rating": 8 }
```

* `rating` is on Velvet's **native 0–10 scale with half-star precision**. Sharesonic's UI
  shows **0–5 stars**; `PlayerViewModel.rateCurrentSong(stars)` converts both ways
  (`stars * 2` when sending, `rating / 2` when reading `EntryDto.rating` back) — comparing or
  storing the two scales directly was a real bug (stars lit up wrong / didn't toggle).
* Pass `rating: null` (UI: tap the active star again, or the explicit clear button) to reset
  a track back to "unrated" — mirrors the Auto-DJ "minimum rating" picker's always-visible
  clear affordance, which is the UX pattern the rating UI was changed to follow.

### Share list and revoke

```
GET  /api/v1/share/list          → [{ playlistId, songCount, expires }]
DELETE /api/v1/share/:playlistId → { "success": true }
```

`cleanupExpiredShares()` in `VelvetRepository` fetches the list and calls DELETE for each share
whose `expires` is in the past. Called fire-and-forget in `FolderBrowserViewModel.init`.

### Native random songs

```
POST /api/v1/db/random-songs
x-access-token: <token>
Content-Type: application/json

{ "ignoreList": [3, 17, 42], "filepathPrefix": "/Music" }

→ { "songs": [{ "filepath": "Music/Artist/Album/track.flac", "metadata": { ... } }], "ignoreList": [3, 17, 42, 88] }
```

Returns **one song per call**. For the **whole-library shuffle** (root level) the app calls it
30 times sequentially, passing the updated `ignoreList` each time, to build a shuffle queue.
Songs have `filepath` as identifier — identical to `file-explorer` `pullMetadata=true` entries.
Replaces Subsonic `getRandomSongs`. (Per-**folder** shuffle uses a different, scalable mechanism —
see "Folder shuffle" below.)

For Auto-DJ, the app uses the **soft-scoring** design ported from Velvet v0.4.0
(`playback/AutoDjOrchestrator.kt`, mirrors the webapp's `docs/autodj-scoring.md`).
It sends `returnAll: true` to get a broad candidate batch scoped only by the true
**hard filters**, then scores every candidate client-side and queues the best —
BPM / musical-key / genre are NOT sent as server filters, they're scoring signals:

```json
{
  "ignoreList": [3, 17, 42],
  "returnAll": true,
  "ignoreVPaths": ["Podcasts"],
  "artists": ["Similar Artist 1", "Similar Artist 2"],
  "ignoreArtists": ["Recent Artist"],
  "minRating": 6,
  "minDuration": 90,
  "maxDuration": 600,
  "allowUnknownDuration": false
}
```

* Client scoring weights (when the similar-artists source has data): similar-artist 35% · BPM 25% ·
  genre 13% · harmonic (Camelot) 7% · year 10% · diversity 10%; the 35% is
  redistributed into BPM/genre/harmonic when there's no similar-artist data. A hard
  artist-repeat floor excludes the last 3 played artists. That floor, the 15-song
  diversity score and the artist-history dedup all compare **collaboration-aware
  identity keys** (`artistKeys()`, ported from the webapp's `_djArtistKeys`), not raw
  credit strings: an artist is the set of names it credits, so "Eric Prydz & Steve
  Angello" is blocked right after "Eric Prydz" and "Mel & Kim vs. Frantique" overlaps
  "Mel & Kim". `CamelotWheel.toCamelot()`
  converts the server's long-form `musical_key` ("A minor") to a Camelot code for
  harmonic scoring — the field is NOT already Camelot.
* **Session anchors** (aligned with upstream v0.10.13). BPM and year blend 60 % the
  current track with 40 % a rolling average of the last 8 picks; the **genre anchor**
  is the dominant genre family of the manually started song (counted twice) plus the
  last 8 picks, and genre continuity scores 60 % against the current track and 40 %
  against that anchor (the anchor alone when the current track has no genre). All
  three anchors re-seed when the user starts a song by hand (`onTrackChanged` treats
  anything the orchestrator did not queue as a manual start). A family is the
  server's `genre-family` when an admin has approved genre-family rules, else a
  keyword match on the genre tag.
* **Similar-artist stickiness.** When the source returns nothing for the current
  artist *mid-session*, the last list that worked is kept instead of dropping the
  similar-artist scope (upstream's `_djNoSimilarFor`). Without it one obscure artist
  widened the pool to the whole library and Auto-DJ rarely found its way back. A
  song the user starts by hand always starts fresh.
* **Learned from skips (Velvet 0.10.13).** With `returnAll`, the server builds a per-user
  profile from the user's quick skips of Auto-DJ picks, drops a song skipped twice within
  30 days and attaches `metadata["skip-penalty"]` (0..1) to the other candidates
  (`VelvetInnerMetadata.skipPenalty` -> `EntryDto.skipPenalty`). `scoreSong` subtracts
  `0.15 x skipPenalty`. Nothing is sent with the request: it is on by default server-side.
  The server can only learn from skips it is told about, so Sharesonic reports its own
  plays and skips like the web player does - see "Play statistics (Wrapped)" below. A
  play only counts as an Auto-DJ pick (`dj_pick`) when `play-start` carries the `dj` trace,
  which `AutoDjOrchestrator` keeps per pick (`DjPickTraces`).
  What was learned is listed in `LearnedSkipsScreen` (bottom of the Auto-DJ settings), with
  "Forget" per entry and for everything:

  ```
  GET  /api/v1/autodj/learned         -> { songs: [{ key, label, skips, excluded }], artists: [{ key, label, skips, penalty }], genres: [...] }
  POST /api/v1/autodj/learned/forget  { kind: "song" | "artist" | "genre", key }
  POST /api/v1/autodj/learned/reset
  ```

  At most 50 entries of each kind. The server keeps the profile for 10 minutes, so a new skip
  can take that long to show; forgetting applies at once. A Velvet without it answers 404.
* **Genre-drift escape** (webapp `_djNextPick`). `genreHistory` keeps the genre tag of the
  last 25 picks. When the pick repeats a genre that already ran 3 times in a row, or one
  that fills 40 % of the window (10+ picks), `pickNext` fetches another batch preferring
  songs outside it; after 5 in a row it also drops the similar-artist scope. Skipped under
  a genre whitelist. Likewise, when the 3-artist hard floor would empty a similar-artist
  pool, the pick is retried without that scope before an artist may repeat.
* **Artist identity** (`artistKeys`) follows upstream `artist-credit.js`: separators `;`,
  `feat/ft/fe./featuring/vs/pres/presents/x`, then `,` `&` `and`; a leaked leading track or
  vinyl-side number (`04. `, `A1. `) is stripped. Unlike upstream a credit made only of short
  or stop-word parts ("U2") still falls back to its whole name.
* `minRating` is the native **0–10** scale, so the 0–5 star setting is sent as
  `stars * 2`.
* `minDuration` / `maxDuration` (seconds) + `allowUnknownDuration` — the v0.4.24
  track-length window; a hard scope filter like `minRating` (never relaxed).
* **Prefetch timing:** the next pick is fetched `EARLY_PREFETCH_MS` (2 s) INTO the
  current track, from the position-polling loop in `PlayerViewModel` — Velvet's own
  timing. It is deliberately not fired at the track-change event itself: that put the
  heavy batch request on the server at the same instant ExoPlayer opened the stream
  and delayed playback start, so the 2 s delay is the point, not an accident. Picking
  early (rather than 25-45 s before the end, as this did until v1.x) makes a manual
  NEXT an instant queue advance instead of a 5-6 s fetch+score round-trip. A backstop
  attempt still runs near the end (`max(25, crossfade + 15)` s) for the case where the
  early one returned nothing. The scoring runs on `Dispatchers.Default`.
  When no `PlayerViewModel` exists (`PlayerUi.isAlive == false`, app closed while playing),
  `PlaybackService` runs the same early + backstop prefetch itself, seeded with the current
  track; `STATE_ENDED` stays as the last resort. ExoPlayer does not resume by itself when a
  track is appended after `ENDED`, so the service seeks to it (`onTimelineChanged`).
* **The player's queue is the reference.** The service can append tracks on its own, so
  `PlayerViewModel.syncQueueFromPlayer` rebuilds the UI queue from the controller whenever
  the media ids differ, and `adoptLiveSession` does it when the app is reopened during
  playback. `QueueSongs` (process-wide, keyed by media id) maps player items back to full
  `EntryDto`s.
* **A search belongs to its queue.** Clearing or replacing the queue, or switching Auto-DJ
  off, cancels the fetch in flight (`AutoDjOrchestrator.cancelFetch`), and a pick that still
  lands on an empty queue is dropped. A late pick must never restart the music.

#### Why a song was picked

`AutoDjOrchestrator.reasonsFor` attaches a `DjPick` to each pick (`EntryDto.djPick`, saved with the
queue): what it has in common with the song playing at that time (similar artist, tempo, genre, years,
key), in the order of the score's weights, else variety. It holds codes, not text: `djReasonText`
words them in the app's language.

### Auto-DJ — similar artists

```
GET /api/v1/lastfm/similar-artists?artist=<name>
x-access-token: <token>
→ { "artists": [...db variants...], "displayArtists": [...], "variantRankMap": { "<variant>": <rank> } }

GET /api/v1/lastfm/status
→ { "serverEnabled": true, "hasApiKey": true, "similarArtists": true, "linkedUser": null }
```

The path keeps `lastfm` for compatibility, but since Velvet 0.10.7 the data comes from ONE
source the server admin picks: **ListenBrainz** (default, no account needed), TIDAL, Last.fm or
Off. Last.fm data requests need Last.fm Pro since 1 Dec 2026 (error 33); without it Velvet
transparently answers from ListenBrainz. The app therefore never assumes a provider: wording
says "similar artists", and an Off / unconfigured source just returns `{ "artists": [] }`.

* `similarArtists` in `/lastfm/status` is false when the source is Off or unconfigured;
  `AutoDjSettingsViewModel.similarAvailable` reads it so the Auto-DJ screen disables the
  switch and says why. Unknown (offline, older server without the field) counts as available.
* ListenBrainz resolves artists through MusicBrainz (about 1 request/s, 8 s server timeout),
  so the first lookup of an unknown artist can fail. `AutoDjOrchestrator.resolveSimilarArtists`
  therefore caches only **successful** answers (empty ones included) per artist; a failed
  lookup is retried on the next pick and, mid-session, keeps the last working list
  (`_djNoSimilarFor`'s `lookupFailed` case).

### On-demand art

```
GET /api/v1/files/art?fp=<filepath>
→ { "aaFile": "d41d8cd98f.jpg" }   // or { "aaFile": null }
```

Extracts embedded album art from any audio file. Returns the cache filename for use with
`GET /album-art/<aaFile>?token=<jwt>`.

`ui/common/CoverFinder.kt` (`PlayerViewModel.covers`) finds the covers of what came without one, once
each, four at a time, only for what is on screen. A song: this call. A folder: one of its songs, else
the first album below it (5 folders looked into at most, `folderArt`). An artist: the server's picture
(`GET /api/v1/artists/image`), else the cover of one of their songs (`artistPicture`). A failed lookup
is tried again the next time the row shows.

### Fresh single-track metadata

```
POST /api/v1/db/metadata
x-access-token: <token>
Content-Type: application/json

{ "filepath": "library/Artist/Album/track.mp3" }

→ { "filepath": "...", "metadata": { bpm, "musical-key", genre, year, track, artist, album, ... }, "rg": {...} }
```

Full server-side metadata for one track. Sharesonic calls this when the Now Playing
info dialog opens (`PlayerViewModel.fetchTrackMetadata()` → `VelvetRepository.getTrackMetadata()`)
so BPM / musical-key / genres / year / track are shown **regardless of how the song was
queued** — search-origin `EntryDto`s don't carry those, so without this fetch the info
dialog would be blank for search results while showing the values for browse/shuffle songs.

**Important — JSON key names on the wire:** the server emits `"musical-key"` (hyphen),
not `"musical_key"` (underscore). The Kotlin `VelvetInnerMetadata` model uses
`@SerializedName("musical-key")` accordingly — a previous underscore version silently
deserialised to null, hiding the key everywhere and starving Auto-DJ harmonic mixing
of its anchor key. This was a real bug. Likewise the tag is **`genre`**, one string that can
name several ("Soul, Funk"): reading a `genres` list left every song without a genre, so
Auto-DJ never scored or filtered on it. `VelvetInnerMetadata.genres` derives the list
`EntryDto.genres` holds.

### Lyrics

```
GET /api/v1/lyrics?artist=<name>&title=<name>&filepath=<vpath>&duration=<seconds>
x-access-token: <token>

→ { "synced": true,  "lines": [{ "time": 12.3, "text": "…" }] }   // timed
| { "synced": false, "lines": [{ "time": null, "text": "…" }] }   // plain
| { "notFound": true }
```

The server matches on artist+title (falling back to parsing "Artist - Title" from a
filename-title) and prefers the DB duration for the given filepath. It fetches from
lrclib.net and **already parses LRC timing into `lines`** — no client-side stripping
needed. Sharesonic calls this from the "Lyrics" entry of the Now Playing ⋮ sheet
(`PlayerViewModel.fetchLyrics()` → `VelvetRepository.getLyrics()` → `SongLyrics`), shown by
`LyricsSheet.kt`. An empty timed line is an instrumental break, kept as "♪".

### Waveform

```
GET /api/v1/db/waveform?filepath=<vpath/...>&prefetch=1
→ { "waveform": [0, 12, 45, ...] }   // 600 loudness levels, 0-255
```

The server decodes the file with ffmpeg the first time (seconds), then answers from its disk
cache. `PlayerViewModel.waveform` turns it into the 112 bar heights and keeps the last 50; the
next queued track is asked for ahead with `prefetch=1` (runs behind live requests). Until it
is known, or when the server has no ffmpeg (503), the bar is a flat line: never an invented
shape.

### Native full-text search

```
POST /api/v1/db/search
x-access-token: <token>
Content-Type: application/json

{ "search": "<query>", "noFolders": false }

→ {
    "folders": [{ "folder_name": "Bob Marley", "browse_path": "/Music/Reggae/Bob Marley" }],
    "artists": [{ "name": "Bob Marley", "variants": ["Bob Marley", "Bob Marley & The Wailers"] }],
    "albums":  [{ "name": "Legend", "filepath": "Music/Reggae/Bob Marley/Legend", "album_art_file": "..." }],
    "title":   [{ "name": "Bob Marley - Could You Be Loved", "filepath": "Music/.../track.mp3", "album_art_file": "..." }],
    "files":   [ ... ]
  }
```

Replaces Subsonic `search3` for all in-app search (`VelvetRepository.search()`). Notes:

* `noFolders: false` is required to get the `folders` array **and** real album filepaths (with
  the default `true`, albums come back with `filepath: false`).
* **`folders`** = real on-disk directories matched by name. `browse_path` (`/vpath/dirpath`) is a
  valid `file-explorer` `directory` — Sharesonic renders these as a "Folders" section and navigates
  to them directly, with no client-side path guessing.
* **`artists`** carry only a normalized display `name` plus `variants` — every raw
  artist/`album_artist` tag value that normalizes to that name (e.g. `01 Ben Liebrand` → `Ben
  Liebrand`). The variants are needed to query the artist's songs, since the tag match is exact.
* `title` items are songs matched by title; `name` is `"Artist - Title"`. `files` are filename-only
  matches (currently not surfaced in the UI).

### Artist folder songs

```
POST /api/v1/db/artist-folder-songs
x-access-token: <token>
Content-Type: application/json

{ "artists": ["Bob Marley", "Bob Marley & The Wailers"] }

→ [ { "filepath": "Music/.../track.mp3", "metadata": { ... } }, ... ]   // bare array
```

Every song whose `album_artist` tag, or `artist` tag when it has no album artist, **exactly** matches one of `artists`. Pass a search
result's normalized name **plus all its `variants`** (the match is exact-string against the raw tag,
not the normalized name). Response shape = `VelvetFileMetaWrapper` (same as `db/random-songs`).
Used when an artist is tapped in search: `SearchViewModel.fetchArtistSongsRaw()` →
`ArtistResultsScreen` lists the tracks; each plays by its own server-verified filepath.

### Folder shuffle / play-all (recursive scan + batch metadata)

Per-folder shuffle **and "Play all"** must gather every track under a folder — but a genre-sized
folder can hold 100k+ files across thousands of sub-directories. A client-side recursive
`file-explorer` walk (one request per sub-folder) hangs forever at that scale, so
`VelvetRepository.collectSongsFast(token, path, ordered)` uses two server-side requests instead:

```
POST /api/v1/file-explorer/recursive   { "directory": "/Music/Reggae" }
  → ["Music/Reggae/Artist/Album/track.mp3", ...]   // every filepath in the subtree, one request

POST /api/v1/db/metadata/batch          ["Music/Reggae/.../track.mp3", ...]
  → { "Music/Reggae/.../track.mp3": { "filepath": ..., "metadata": { ... } }, ... }
```

* The recursive scan can take a while server-side on huge folders, so these calls use a **longer read
  timeout** — `VelvetClient.buildLongTimeout()` (300 s) instead of the default 60 s.
* The result is **capped at `SHUFFLE_MAX` (5000) tracks**. Shuffle (`ordered = false`) samples
  randomly across the whole folder (shuffle the filepaths, then take the cap); **Play all**
  (`ordered = true`) sorts the filepaths and takes the cap as a **prefix**, in deterministic
  path order (the recursive endpoint has no `sort` field). Folders under the cap are taken in full.
  Metadata is fetched in chunks of `METADATA_CHUNK` (2000) to bound each payload; unindexed files
  fall back to a minimal `EntryDto` (filepath only) so they stay playable.
* Entry points (`FolderBrowserViewModel`): `shuffleCurrent()` (random) and `playAllFolder()`
  (ordered, never at the library root). In the Folder Browser both are in the header of a list of
  tracks, else FABs (Play only when the folder holds a track) — a leaf folder plays its visible rows in order with no network; a folder with subfolders
  collects the subtree — and both are rows in a folder's long-press / TV `⋮` menu.
* `collectSongs()` (the old recursive client walk) is **still used by `shareFolder()`** — only
  shuffle / play-all switched to the fast path.

### Play statistics (Wrapped)

Sharesonic reports what it plays to Velvet exactly like the web player (`src/api/wrapped.js`),
so a phone / TV session shows up in Wrapped, raises the play counts ("recently played",
"most played") and feeds the server-side skip learning that Auto-DJ reads back as
`skip-penalty`. Without it a skip made in Sharesonic taught Velvet nothing. One switch,
**Report plays to Velvet** (`AutoDjSettings.reportPlays`, default on, bottom of the Auto-DJ
screen), turns all of it off.

```
POST /api/v1/wrapped/play-start  { filePath, sessionId, source, dj? } → { ok, eventId, resumed? }
POST /api/v1/wrapped/play-end    { eventId, playedMs }   // natural end
POST /api/v1/wrapped/play-skip   { eventId, playedMs }   // interrupted for another track
POST /api/v1/wrapped/play-stop   { eventId, playedMs }   // stopped / service destroyed
POST /api/v1/wrapped/pause       { eventId }             // user pause
POST /api/v1/wrapped/session-end { sessionId }
POST /api/v1/db/stats/log-play   { filePath }            // play count + last played
```

* Joi rejects unknown keys and wants `playedMs` as an integer, so the request bodies carry
  exactly these fields (`PlayStartRequest`, `PlayEventRequest`, ...).
* `source` is `manual | shuffle | playlist | autodj` (`PlayContext`, set by
  `PlayerViewModel.playQueue(songs, source)`); with Auto-DJ on, every play is `autodj`, as
  in the web player's `_wrappedSource`.
* `dj` is the decision trace (`PlayDjTrace`: pool size, score, similar-artist count, escape,
  `dropArtist`, current BPM / key / year / genre). It is only sent for tracks the Auto-DJ
  itself picked, and its presence is what makes the server flag the play `dj_pick = 1`, the
  only plays skip learning reads. The orchestrator stores it in `DjPickTraces` keyed by
  filepath; the service takes it when the track starts.
* Skip learning counts a skip when `played_ms < max(30 s, 30 % of the track)`. `playedMs`
  is measured from where the play began. A resumed track is not counted as a new play: no
  `log-play` when it starts more than 5 s into the track, nor when the server answers `resumed`.
* **Where it lives:** `PlayStatsListener` (a `Player.Listener`) and `PlayStatsReporter`
  in `playback/PlayStatsReporter.kt`, attached to the ExoPlayer in `PlaybackService`, not in the
  ViewModel, so reporting continues after the activity is gone. Mapping: play-start when a
  track is actually *playing* (not merely restored); `onPositionDiscontinuity` AUTO_TRANSITION
  -> play-end, SEEK to another item -> play-skip, REMOVE -> skip (or stop when the queue is
  empty); `STATE_ENDED` -> play-end, `STATE_IDLE` -> play-stop; user pause -> `pause`.
* Requests go through one sequential queue (the closing call needs the `eventId` that
  play-start answers); failures are logged and dropped (a 401 renews the token, like every call).
  Off until the stored setting is read, so a user who disabled it never leaks a play.

### Listening statistics

```
GET /api/v1/user/wrapped?period=weekly|monthly|quarterly|half-yearly|yearly&offset=0
→ { total_plays, unique_songs, total_listening_ms, new_discoveries,
    top_songs: [{ hash, title, artist, aaFile, play_count, total_played_ms }],
    top_artists: [{ artist, play_count, total_played_ms }],
    listening_by_hour: [24], listening_by_weekday: [7, Monday first], from_ms, to_ms, ... }
```

* `offset` goes from 0 (current period) to -260. Periods and hours are in the **server's** time zone.
* It only counts plays reported to Velvet (see above), from every player.
* Songs come with a content `hash`, no path: `VelvetRepository.findSongByHash` finds the file whose
  `metadata.hash` is the same among the songs of that artist.
* The artist is the **song's** tag, while `artist-folder-songs` matches the album artist when there is
  one (so it misses songs on compilations). `songsOfArtist` / `findSongByHash` therefore use
  `POST /api/v1/smart-playlists/run` `{ filters: { artistSearch }, limit: 1000 }`, which lists the songs
  whose own tag contains the text (nothing is saved); the exact tag is then kept on the client.
  `random-songs` with `returnAll` + `artists` doesn't fit: it samples 10 songs per artist.

### Automatic playlists

```
GET    /api/v1/smart-playlists        → { playlists: [{ id, name, filters, sort, limit_n }] }
POST   /api/v1/smart-playlists        { name, filters, sort, limit } → { id, name }
PUT    /api/v1/smart-playlists/:id    { name, filters, sort, limit }
DELETE /api/v1/smart-playlists/:id
POST   /api/v1/smart-playlists/run    { filters, sort, limit } → { songs: [{ filepath, metadata }] }
POST   /api/v1/smart-playlists/count  { filters } → { count }
GET    /api/v1/db/genres              → { genres: [{ genre, cnt }] }
```

* `filters`: `genres`, `yearFrom`, `yearTo`, `minRating` (0-10, 2 per star), `playedStatus`
  (`any | never | played`), `minPlayCount`, `starred`, `artistSearch`, `selectedVpaths`, `freshPicks`.
  Unknown keys are refused. `limit` is 1000 at most, `count` ignores it.
* `sort`: `artist | album | year_asc | year_desc | rating | play_count | last_played | random`.
  `freshPicks` means `random` whatever the sort: the client applies it (`SmartPlaylist.effectiveSort`).
* A name in use answers **409** (`SMART_NAME_TAKEN`), not 400 like plain playlists.
* Sharing one makes a link to the songs it holds at that moment.

### Home-screen widget

Glance widget (`widget/`), in any size from 2x1 up.

* **Commands.** The buttons run in the service's process and call it directly
  (`PlaybackService.runFromWidget`). While music plays the order goes straight to the player. Otherwise
  (paused, or app and service gone) the service is started in the foreground first, since Android cuts off a
  player that starts in the background; it restores the session saved by `PlaybackStateStore` if no queue is
  loaded, runs the command and plays. It must call `startForeground` right away (`showStartingNotification`),
  before loading anything. Every button ends with music playing, except a pause.
* **Who writes what.** `WidgetPublisher`, in the service, is the only one that puts the current track on the
  widget; the ViewModel doesn't. The play button follows `Player.wantsToPlay`, not `isPlaying`, which drops at
  each change of track. When no player event will come (process just started, service destroyed, widget just
  placed), `syncWidgets` shows the saved session. Theme, accent, language, Auto-DJ and repeat are not copied:
  `WidgetLook` reads them from the settings, inside `provideContent` (what is read outside is frozen for the
  session), and a change needs `redrawWidgets`.
* **Layout.** `SizeMode.Exact`: each length is worked out from the widget's real size, never fixed, and buttons
  that don't fit are left out (repeat, then Auto-DJ). Four layouts: one line, cover beside the buttons, cover
  over the buttons (4x2), centred (narrow or tall).
* **Drawing.** Glance's `cornerRadius` does nothing before Android 12: discs are drawables, and the cover and
  background are rounded in their bitmap. A tint must be opaque; transparency comes from the drawable
  (`widget_circle_soft`).
* While the app is closed the service saves the session itself (`saveSession`), or the next start would go back
  to the track that was playing when the app was closed.

### Ratings, saved session

* A rating can come from the app or the widget: both call `QueueSongs.setRating`, whose `ratings` flow
  keeps the other one up to date.
* The app, the service and the widget all write the saved session: `PlaybackStateStore` runs the writes in
  the order of the calls and replaces the file in one go.

### Telling the user about a failure

A ViewModel action with no screen state of its own (playlist add / remove / rename / reorder,
save queue) reports a failure with `UserMessages.show(R.string.…)`. `ui/components/MessageBanner.kt`,
drawn over the whole app by `MainActivity`, shows the latest one in the app's language: a card that
slides in from the top and never moves the page. Never add an error line inside the player or a list.
A track that can't be played uses it too, with the reason and a Retry button
(`PlayerViewModel.showPlaybackError`); the message goes away as soon as the player is prepared again.
Never drop a `Result.Error` from an action the user asked for.
`Result.Error.code == VelvetRepository.NAME_TAKEN` (400) means the playlist name is in use.

### Stored credentials

`SettingsRepository` encrypts the password and token with an Android Keystore key
(`SecretBox`); a DataStore migration converts what older versions stored in clear. Backups
hold only the settings file (`xml/backup_rules.xml`, `xml/data_extraction_rules.xml`), whose
secrets can't be decrypted on another device: the user signs in again there. Don't write a
URL carrying `?token=` to disk (the widget state strips it).

### Audio focus, headphones, screen off

All three are ExoPlayer builder options in `PlaybackService.onCreate`, not our own code:

* `setAudioAttributes(…, handleAudioFocus = true)`: a call or another app's sound pauses the music
  and it resumes afterwards; a short sound only lowers the volume; another music app pauses it for
  good. While it waits for a call to end, `playWhenReady` stays true and only `isPlaying` is false:
  don't take `!isPlaying` for "the user paused".
* `setHandleAudioBecomingNoisy(true)`: pauses when headphones are unplugged or disconnected. Only
  the option below makes it resume.
* `setWakeMode(C.WAKE_MODE_NETWORK)`: CPU and Wi-Fi stay awake only while playing. Needs the
  `WAKE_LOCK` permission.

### Bluetooth resume

`playback/BluetoothResume.kt`, off by default (`SettingsRepository.resumeOnBluetooth`). The music starts
again when the **same** Bluetooth device whose disconnection paused it is back within 30 min, and nothing
else plays by then. A pause by the user, a call, wired headphones or another device never start anything.
While it waits, `PlaybackService.onUpdateNotification` keeps the service in the foreground: Android stops
a paused service after a few minutes and refuses to start one from the background.

### Repeat and shuffle

* **Repeat** is the player's own `repeatMode`, saved by the service (`SettingsRepository.repeatMode`).
  One button: off → queue → track → off. Auto-DJ stays on while the queue repeats but adds nothing
  (`PlayerState.autoDjAdds`, to use instead of `autoDjEnabled` wherever a pick is made), and turning Auto-DJ
  on ends it. Use `PlayerState.nextIndex` / `previousIndex`, never `queueIndex ± 1`: the queue may wrap.
* **Shuffle** reorders the real queue around the current track (`QueueShuffle.kt`) instead of using
  ExoPlayer's shuffle mode, so the queue page shows what comes next and indices keep their meaning.
  `PlayerState.unshuffledIds` is the order to go back to; it is saved with the session. Every shuffle
  action of the app goes through `PlayerViewModel.playShuffled(songs)`, given the songs **in order**.
* A track repeated on its own (`MEDIA_ITEM_TRANSITION_REASON_REPEAT`) counts as a new listen, but is not a
  new song for the Auto-DJ history.

### Player errors

After a failed track ExoPlayer is `IDLE` and a seek doesn't wake it. `PlaybackService`
prepares it again on any seek that follows an error (`onPositionDiscontinuity`), whoever asked
for it; `Player.togglePlayPause()` does the same for the play button.

### Scrobbling

Sharesonic reports playback to Velvet, which forwards to the user's configured **Last.fm**
and **ListenBrainz** accounts. No API keys are needed in the app — Velvet uses its own.
Calls are fire-and-forget; silently ignored if the services are not configured.

Both the ping and the scrobble require the track to be **playing**: a session restored paused
at launch sends neither, and one restored past 50 % counts as already scrobbled.

**ListenBrainz — "now playing" ping** (sent on track start):
```
POST /api/v1/listenbrainz/playing-now
x-access-token: <token>
{ "filePath": "Music/Artist/Album/track.mp3" }
```

**Last.fm scrobble** (sent after 50% of track played):
```
POST /api/v1/lastfm/scrobble-by-filepath
x-access-token: <token>
{ "filePath": "Music/Artist/Album/track.mp3" }
```

**ListenBrainz scrobble** (sent after 50% of track played):
```
POST /api/v1/listenbrainz/scrobble-by-filepath
x-access-token: <token>
{ "filePath": "Music/Artist/Album/track.mp3" }
```

Legacy: for any Subsonic integer-ID song, scrobbling would use `scrobble.view` (see below) — but
native search no longer produces such songs, so this path is dormant.

## Equalizer

Native Android per-band equalizer wired to the ExoPlayer audio session.

* [PlaybackService.kt](app/src/main/kotlin/com/tiritibambix/sharesonic/playback/PlaybackService.kt) generates a stable audio session id via `AudioManager.generateAudioSessionId()`, binds it to the ExoPlayer with `setAudioSessionId(...)`, then attaches an `android.media.audiofx.Equalizer` via [EqualizerController](app/src/main/kotlin/com/tiritibambix/sharesonic/playback/EqualizerController.kt) (a process-wide singleton — the effect is not addressable through `MediaController`, so a shared holder is the simplest bridge from the service to the settings screen).
* Persistence: [SettingsRepository.eqSettings](app/src/main/kotlin/com/tiritibambix/sharesonic/data/settings/SettingsRepository.kt) stores `enabled: Boolean` + `bandsMb: List<Short>` in DataStore; band gains are re-applied by `PlaybackService.applySavedEqualizer()` on service start.
* UI: [EqSettingsScreen.kt](app/src/main/kotlin/com/tiritibambix/sharesonic/ui/settings/EqSettingsScreen.kt) — enable/disable switch, per-band sliders (frequency label + signed dB gain), "Reset to flat". Shows a graceful "Equalizer not available" state on devices/emulators without an EQ effect (`EqualizerController.available == false`).
* Reachable from **both** the drawer (in `FolderBrowserScreen.DrawerMenuItems`) and the top-level Settings menu (in `SettingsScreen`).

## Crash reporter

An in-app uncaught-exception handler so crashes can be diagnosed without adb.

* [SharesonicApp.kt](app/src/main/kotlin/com/tiritibambix/sharesonic/SharesonicApp.kt) is the `Application` class (registered as `android:name=".SharesonicApp"` in `AndroidManifest.xml`). Its `onCreate()` installs a `Thread.setDefaultUncaughtExceptionHandler` that logs the stack trace (tag `SharesonicCrash`) **and** persists it synchronously in `SharedPreferences` (`sharesonic_crash` / `last_crash`) before delegating to the previous handler so the OS still shows its normal crash behaviour.
* On the next launch, [MainActivity](app/src/main/kotlin/com/tiritibambix/sharesonic/MainActivity.kt) reads the saved trace once and shows it in a copyable `AlertDialog` ("Previous crash"), then clears the entry when dismissed.

## Subsonic API Endpoints (legacy / dormant)

Search now uses the **native** `/api/v1/db/search` (see "Native full-text search" above), so the
Subsonic API (`/rest/`) is **no longer used for search** — and never for streaming, sharing,
browsing, or shuffle. The `SubsonicRepository` code paths below survive only as a defensive
fallback for songs carrying a Subsonic **integer** ID (`id.all { it.isDigit() }`), which the native
search no longer produces — so in practice they are dormant.

**Important:** Velvet Subsonic IDs are plain integer database row IDs (e.g. `42`), valid only with
other Subsonic endpoints. Do NOT use file content hashes as Subsonic IDs.

* `search3` — legacy full-text search (returns integer IDs); superseded by native `db/search`
* `createShare` — share a numeric-ID song (only if one somehow originates from Subsonic)
* `getCoverArt` — cover art for numeric-ID songs
* `scrobble` — report playback for integer-ID songs (`submission=false` on start, `true` at 50%)

Subsonic auth: `u=<username>`, `p=<plain-text password>`, `v=1.16.1`, `c=Sharesonic`, `f=json`

Reference: https://www.subsonic.org/pages/api.jsp

### Dual-path streaming and sharing

Songs have two origins with different identifiers:

| Origin | `EntryDto.id` | Stream URL | Share | Scrobble |
|---|---|---|---|---|
| `file-explorer` (browsing) | filepath string | `/media/<id>?token=<jwt>` | `POST /api/v1/share` | native LFM + LB |
| `db/random-songs` (shuffle-all) | filepath string | `/media/<id>?token=<jwt>` | `POST /api/v1/share` | native LFM + LB |
| `db/search` (search results) | filepath string | `/media/<id>?token=<jwt>` | `POST /api/v1/share` | native LFM + LB |
| `search3` (legacy, dormant) | numeric string (`"42"`) | `/rest/stream.view?id=42&...` | `createShare?id=42` | `scrobble.view?id=42` |

The app distinguishes Subsonic integer IDs by checking `id.all { it.isDigit() }`. Both shuffle and
native `db/search` now yield filepath IDs, so the `search3` (numeric) row is legacy only — no
in-app path currently produces integer IDs.

## Build & Distribution

* Build system: Gradle
* CI: GitHub Actions
* On every push (any branch): build a debug APK named `sharesonic-artifact-<run>.apk` (where `<run>` is the GitHub Actions run number, passed via `-PartifactRun`) and upload it as a workflow artifact. `versionCode` is also set to `<run>` so successive debug installs upgrade cleanly. Historical note: this used to be `sharesonic-artifact+<run>.apk`, but `actions/upload-artifact@v4` rejects `+` in artifact names — the upload appeared to succeed but the file was silently invalidated server-side, producing no downloadable artifact.
* Debug builds are signed with the fixed key `app/debug.keystore`, committed on purpose so that one artifact installs over another. It is not a secret; releases use the private key from the repository secrets, so a debug build and a release can't replace each other
* On every git tag (`v*`): build a signed release APK named `sharesonic-v<versionName>.apk` (`versionName` derived from the tag) and publish it as a GitHub Release asset
* **Releases page**: https://github.com/Tiritibambix/Sharesonic/releases
* **Obtainium** (auto-update): `obtainium://add/https://github.com/Tiritibambix/Sharesonic`

The APK-naming split lives in [app/build.gradle.kts](app/build.gradle.kts) (`applicationVariants.all { ... outputFileName = ... }`). Non-release builds default to `sharesonic-artifact-local.apk` when built without `-PartifactRun`.

## GitHub Actions Workflow Requirements

The workflow must:

* Run on `ubuntu-latest`
* Use `actions/setup-java` with JDK 17
* Cache Gradle dependencies
* Build with `./gradlew assembleDebug -PartifactRun=<run_number> -PversionCode=<run_number>` on push
* Build with `./gradlew assembleRelease -PversionName=<tag> -PversionCode=<run_number>` on tag
* Attach the APK to the GitHub Release automatically

## Out of Scope for v1

* Offline caching / download for offline playback
* Multiple server profiles
* Android Auto support
* Chromecast / DLNA casting
* Generic Subsonic server support (Navidrome, Airsonic…) — planned post-v1
