<p align="center">
  <img src="docs/sharesonic_banner.png" width="720" alt="Sharesonic">
</p>

# Sharesonic

> *Rediscover your music library. One shuffle at a time. Share what you find.*

Sharesonic is an Android client for **[Velvet](https://github.com/aroundmyroom/Velvet)**, the self-hosted music server. It is built around a single philosophy: **your music collection is too large to listen to linearly: let chance guide you, then share what surprises you.**

---

## Download

[![GitHub Release](https://img.shields.io/github/v/release/Tiritibambix/Sharesonic?style=for-the-badge&logo=android&color=8b5cf6&cacheSeconds=3600)](https://github.com/Tiritibambix/Sharesonic/releases/latest)

Download the latest APK directly from the [Releases](https://github.com/Tiritibambix/Sharesonic/releases/latest) page.

### Auto-updates with Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) installs Sharesonic from GitHub Releases and keeps it up to date automatically.

<a href="https://apps.obtainium.imranr.dev/redirect.html?r=obtainium://add/https://github.com/Tiritibambix/Sharesonic"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" height="60"></a>

---

## Why Sharesonic?

Most music apps are built around curation: playlists you already know, albums you already love, artists you already follow. That works fine for a library of a few hundred tracks. It breaks down when you self-host thousands of albums accumulated over years.

Sharesonic is built for the other scenario: the large, chaotic, lovingly disorganised self-hosted library where the best discoveries happen by accident.

- **Shuffle a whole library**: hit shuffle at the root level and let random tracks from your entire collection play back-to-back. You will hear things you forgot you had.
- **Shuffle a folder**: narrow the randomness to a genre, a decade, an artist. Still surprising, still exploratory, with a little more context.
- **Browse by folder**: the folder tree is the primary navigation mode. Your directory structure, exactly as you organised it on the server.
- **Share what you find**: when shuffle surfaces something worth passing on, one tap generates a public share link and opens the Android share sheet. Send it to anyone.

---

## Features

| Feature | Details |
|---|---|
| **Home screen** | Your folders in a row, then recently added albums, continue listening, what you played yesterday or the same day last week, month and year, nostalgia and current favourites, with one-tap Auto-DJ. Pull down to refresh |
| **Mixes** | On the Home screen: what you usually play around this time, songs you forgot, artists close to the ones you love, and gems you never played |
| **Folder browsing** | Navigate your full directory tree from root to individual tracks |
| **Shuffle library** | Server-side random pick via native Velvet API, 30 tracks, no repeats |
| **Album view** | An album folder opens on its cover, artist, year and length, with Play and Shuffle, then its tracks by number |
| **Shuffle folder** | Shuffle every track under any sub-directory. Gathered server-side (recursive scan + batch metadata) so it scales to huge folders; very large folders (100k+ tracks) are randomly sampled down to 5000 |
| **Play folder** | Play everything under a folder in order, in one tap, from the folder's play button or its long-press menu |
| **Auto-DJ** | Continuous smart queue that scores a batch of candidates and always plays the best fit: similar artists (ListenBrainz, TIDAL or Last.fm, whichever the Velvet server uses), BPM continuity, harmonic mixing (Camelot wheel), genre, year/era, artist cooldown, a track-length window, keyword filter (skip songs whose title / artist / album / filename contains any of these words), crossfade. It learns from the picks you skip early (Velvet 0.10.13+); the Auto-DJ screen lists what it learned and lets you make it forget a song, an artist, a genre or everything. Toggle the headphones icon in the mini player or Now Playing |
| **Auto-DJ at hand** | Hold the Auto-DJ button for its main settings. Each song it picks says why: close to an artist, similar tempo, same genre, same years, matching key |
| **Shared Auto-DJ settings** | Optional: the same Auto-DJ settings in Sharesonic, in Velvet's web player and on your other devices. Off, each device keeps its own |
| **Repeat and shuffle** | Repeat the queue or the track; shuffle what is left to play, and get the original order back |
| **Share link on track** | Native Velvet share API → public `server/shared/XXXXXXXXXX` URL → Android share sheet |
| **Share link on folder** | Long-press any folder → recursively collects every track inside it (including subfolders) and generates a single public link for the whole folder |
| **Share queue** | Generate one public link for the *entire current queue* in a single tap, straight from the queue view |
| **Manage shared links** | "Public Links" screen (drawer) lists every link you've created with its song count and expiry: copy, open, or revoke each one |
| **Star ratings** | Rate the current track 0-5 stars from Now Playing, synced live to Velvet's native rating, with an explicit one-tap way back to "unrated" |
| **Now Playing** | Non-scrolling full-screen player: cover art with an ambient gradient tinted by the artwork's dominant colour, waveform seek bar drawn from the track's real loudness (tap or drag to seek), swipe the cover (or the mini player) to change track, title/artist/album, format/bitrate, star rating, generously spaced controls, and Share / Playlist actions |
| **Themes & accent** | Six built-in themes plus a runtime accent colour: presets, a full HSV picker, or a **Dynamic** mode that re-tints the whole app from the current track's artwork, the same colour as the Now Playing glow |
| **Track info dialog** | Full metadata for the current track: title, artist, album, year, track, genres, BPM, key, duration, format, bitrate, sample rate, channels, rating, and the selectable file path. Missing fields are fetched fresh from the server on open |
| **Calls and headphones** | Music pauses during a call and resumes after it, pauses when headphones are unplugged, and keeps playing with the screen off. Optionally, it starts again when your Bluetooth headset or car comes back |
| **Sleep timer** | Set a countdown (15 / 30 / 45 / 60 / 90 min presets or a custom value) from the Now Playing "More" sheet. Playback pauses when it fires; the remaining time shows live |
| **Lyrics** | Fetch and display lyrics for the current track from the Now Playing "More" sheet (synced or plain, whichever the server has). Synced lyrics follow the song; tap a line to play from it. Loading / found / "none" / error states handled |
| **Equalizer** | Native Android per-band equalizer reachable from the drawer or Settings: on/off switch, per-band gain sliders, "reset to flat" |
| **Add to queue** | Swipe left on any track in the browser. **Play next**, in the long-press menu, puts it right after the current track |
| **Undo** | A track removed from the queue by mistake can be put back in place for a few seconds |
| **Add to playlist** | Swipe right on a track in the browser, or tap "Playlist" in Now Playing. The frosted-glass picker lets you create a new playlist inline (name it and add in one step) or pick an existing one |
| **Playlist management** | Create, rename, delete, share; add/remove tracks; **drag-to-reorder** tracks with long-press; play all or shuffle |
| **Automatic playlists** | Set rules (genres, years, minimum rating, artist, already played or not) and the playlist fills itself, always up to date: "70s reggae, 4 stars and up". They are Velvet's smart playlists, so they are shared with its web player |
| **Save queue as playlist** | From the queue view, save every track currently queued as a brand-new named playlist in one tap |
| **Search** | Pill-shaped, Material You search bar with full-text search grouped into Folders, Artists, Albums and Songs. Tapping a folder navigates straight to it; tapping an artist opens a list of that artist's tracks (featuring/variant spellings included); swipe or long-press any song result to add it to the queue or a playlist. Folders, artists and albums show their picture |
| **Scrobbling** | Playback reported to Velvet, forwarded to Last.fm + ListenBrainz (no API keys needed). Requires **"Scrobble from External Apps"** to be enabled in Velvet's server settings; otherwise Velvet silently ignores the scrobble calls |
| **Listening statistics** | Per week, month or year: time listened, favourite artists and songs, and when you listen, by hour and by day. Tap an artist to list their songs, a song to play it |
| **Play statistics** | Plays, skips and pauses reported to Velvet exactly like its web player: they feed Wrapped, the play counts and Auto-DJ skip learning, so listening here and on the web add up. One switch at the bottom of the Auto-DJ screen turns it off |
| **Language** | 12-language UI (English, Nederlands, Deutsch, Français, Español, Italiano, Português, Polski, Русский, 中文, 日本語, 한국어) plus "System default". Pick from the drawer or Settings hub; the app relaunches instantly in the chosen language |
| **Crash reporter** | If the app ever crashes, the full stack trace is shown in a copyable dialog on the next launch. No adb needed to diagnose |

---

## Screenshots

<div align="center">
  <table>
    <tr>
      <td align="center"><img src="docs/screenshots/01-Home.jpg" width="160" alt="Home"/><br/>Home<br/><sub>Velvet</sub></td>
      <td align="center"><img src="docs/screenshots/02-Now Playing.jpg" width="160" alt="Now Playing"/><br/>Now Playing<br/><sub>Velvet</sub></td>
      <td align="center"><img src="docs/screenshots/03-Home mixes.jpg" width="160" alt="Home mixes"/><br/>Home mixes<br/><sub>Velvet</sub></td>
      <td align="center"><img src="docs/screenshots/04-Synced lyrics.jpg" width="160" alt="Synced lyrics"/><br/>Synced lyrics<br/><sub>Velvet, accent from the cover</sub></td>
    </tr>
    <tr>
      <td align="center"><img src="docs/screenshots/05-Album.jpg" width="160" alt="Album"/><br/>Album<br/><sub>Dark</sub></td>
      <td align="center"><img src="docs/screenshots/06-Queue.jpg" width="160" alt="Queue"/><br/>Queue<br/><sub>Dark</sub></td>
      <td align="center"><img src="docs/screenshots/07-Statistics.jpg" width="160" alt="Statistics"/><br/>Statistics<br/><sub>Light</sub></td>
      <td align="center"><img src="docs/screenshots/08-Search.jpg" width="160" alt="Search"/><br/>Search<br/><sub>Light</sub></td>
    </tr>
    <tr>
      <td align="center"><img src="docs/screenshots/09-Auto-DJ settings.jpg" width="160" alt="Auto-DJ settings"/><br/>Auto-DJ settings<br/><sub>Legacy</sub></td>
      <td align="center"><img src="docs/screenshots/10-Automatic playlist.jpg" width="160" alt="Automatic playlist"/><br/>Automatic playlist<br/><sub>Legacy</sub></td>
      <td align="center"><img src="docs/screenshots/11-Folders.jpg" width="160" alt="Folders"/><br/>Folders<br/><sub>Colourblind-safe</sub></td>
      <td align="center"><img src="docs/screenshots/12-Share link.jpg" width="160" alt="Share link"/><br/>Share link<br/><sub>High-Contrast</sub></td>
    </tr>
  </table>
</div>

---

## Server compatibility

Sharesonic is built for **[Velvet](https://github.com/aroundmyroom/Velvet)** (v0.10.5+, v0.10.13 recommended for Auto-DJ skip learning; Auto-DJ tracks Velvet's soft-scoring redesign and its track-length filter). It uses Velvet's native API for everything: browsing, streaming, sharing, shuffle, Auto-DJ, playlist management, and search. The Subsonic compatibility layer is now only a dormant legacy fallback.

Generic Subsonic servers (Navidrome, Airsonic, etc.) are not supported yet, planned for a future release.

---

## Why no iOS version?

Sharesonic is Android-only by design, for three reasons:

- **Philosophy**: Sharesonic is free, open, and installed by sideloading, kept up to date automatically through Obtainium. That matches Velvet's self-hosted spirit: your server, your music, your device, no gatekeeper. iOS has no equivalent open path; everything has to go through the App Store and its review.
- **Hardware**: building, signing and shipping an iOS app requires a Mac and Xcode. Sharesonic is developed on Windows, so there is simply no machine that can produce an iOS build.
- **Cost**: putting an app on iPhones means a paid Apple Developer account at $99/year, forever, just to hand out a free app.

If you are on iOS, **Velvet's own web player** works in Safari and can be added to your home screen. It is the recommended way to reach your library from an iPhone or iPad.

---

## Installation

### Direct download

1. Download the latest APK from [Releases](https://github.com/Tiritibambix/Sharesonic/releases/latest)
2. On your Android device: **Settings → Security → Install unknown apps** → allow your browser or file manager
3. Open the downloaded APK and install
4. Launch Sharesonic, enter your Velvet server URL, username and password, tap **Test** then **Save**

### Obtainium (recommended, auto-updates)

1. Install [Obtainium](https://github.com/ImranR98/Obtainium)
2. Tap the badge below or add `https://github.com/Tiritibambix/Sharesonic` manually

<a href="https://apps.obtainium.imranr.dev/redirect.html?r=obtainium://add/https://github.com/Tiritibambix/Sharesonic"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" height="60"></a>

---

## Building from source

### Prerequisites

- JDK 17
- Android SDK with build tools for API 35
- A `local.properties` file at the project root with your SDK path:

```properties
sdk.dir=/path/to/your/Android/Sdk
```

### Debug build

```bash
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

### Release build

```bash
./gradlew assembleRelease
# APK: app/build/outputs/apk/release/app-release-unsigned.apk
```

---

## CI / CD

GitHub Actions runs on every push and tag:

| Trigger | Action |
|---|---|
| Push to any branch | Build debug APK named `sharesonic-artifact-<run>.apk`, upload as workflow artifact |
| Tag `v*` | Build signed release APK named `sharesonic-v<version>.apk`, create GitHub Release, attach APK |

---

## How it works

Sharesonic runs entirely on Velvet's native API; a Subsonic compatibility layer remains only as a dormant legacy fallback.

### Velvet native API (primary)

| Endpoint | Purpose |
|---|---|
| `POST /api/v1/auth/login` | JWT authentication |
| `GET /api/v1/auth/refresh` | Refresh JWT on boot |
| `POST /api/v1/file-explorer` | Folder browsing + file metadata |
| `POST /api/v1/db/recent/added` | Recently added albums (Home) |
| `POST /api/v1/db/stats/recently-played` | Continue listening (Home) |
| `POST /api/v1/db/stats/most-played` | Nostalgia and current favourites (Home) |
| `GET /api/v1/db/home-summary` | Listening counters and "same day" shelves (Home) |
| `POST /api/v1/file-explorer/recursive` | Every filepath under a folder in one request (folder shuffle) |
| `POST /api/v1/db/metadata/batch` | Batch metadata for a list of filepaths (folder shuffle) |
| `POST /api/v1/db/search` | Full-text search (folders, artists, albums, songs) |
| `POST /api/v1/db/artist-folder-songs` | All tracks for an artist tag (tapping an artist in search) |
| `POST /api/v1/db/metadata` | Fresh, full metadata for one track (bpm / musical-key / genres, for the Track Info dialog) |
| `GET /api/v1/db/waveform` | Loudness of a track over time, for the seek bar |
| `GET /api/v1/lyrics` | Lyrics for a track (server-parsed synced or plain, for the Lyrics sheet) |
| `GET /media/<filepath>?token=<jwt>` | Audio streaming (each path segment percent-encoded) |
| `GET /album-art/<file>?token=<jwt>` | Cover art |
| `GET /api/v1/files/art` | Cover of a song that came without one |
| `GET /api/v1/artists/image` | Picture of an artist |
| `POST /api/v1/share` | Generate public share link for a track or the whole queue (`time` = days) |
| `POST /api/v1/db/rate-song` | Rate / clear the rating of a track (native 0–10 half-star scale) |
| `GET /api/v1/share/list` | List own share links |
| `DELETE /api/v1/share/:id` | Revoke a share link |
| `POST /api/v1/db/random-songs` | Random song for shuffle (called 30×); Auto-DJ candidate batch (`returnAll`, scored client-side) |
| `GET /api/v1/lastfm/similar-artists` | Similar artists for Auto-DJ (source chosen server-side: ListenBrainz, TIDAL or Last.fm) |
| `GET /api/v1/lastfm/status` | Whether that similar-artists source is available (greys out the Auto-DJ switch when it is not) |
| `GET /api/v1/history` | What you played and when, for the "around this time" mix |
| `POST /api/v1/db/songs-by-artists` | Songs of artists similar to a favourite one, for the mixes |
| `GET /api/v1/user/wrapped` | Listening statistics for a week, a month or a year |
| `GET /api/v1/autodj/learned` | What Auto-DJ learned from your skips |
| `POST /api/v1/autodj/learned/forget`, `reset` | Forget one entry, or everything |
| `/api/v1/smart-playlists` | List, create, change and delete automatic playlists |
| `POST /api/v1/smart-playlists/run`, `/count` | Songs matching a set of rules, and how many |
| `GET /api/v1/db/genres` | Genres of the library |
| `GET /api/v1/playlist/getall` | List playlists |
| `POST /api/v1/playlist/load` | Load playlist tracks |
| `POST /api/v1/playlist/add-song` | Add track to playlist |
| `POST /api/v1/playlist/remove-song` | Remove track from playlist |
| `POST /api/v1/playlist/save` | Create / rename playlist |
| `DELETE /api/v1/playlist/:name` | Delete playlist |
| `POST /api/v1/lastfm/scrobble-by-filepath` | Scrobble to Last.fm at 50% |
| `POST /api/v1/listenbrainz/playing-now` | "Now playing" ping to ListenBrainz on track start |
| `POST /api/v1/listenbrainz/scrobble-by-filepath` | Scrobble to ListenBrainz at 50% |
| `POST /api/v1/wrapped/play-start` | Open a play (source, Auto-DJ decision trace); answers its `eventId` |
| `POST /api/v1/wrapped/play-end`, `play-skip`, `play-stop` | Close it: natural end, interrupted for another track, stopped |
| `POST /api/v1/wrapped/pause` | The user paused |
| `POST /api/v1/wrapped/session-end` | Close the listening session |
| `POST /api/v1/db/stats/log-play` | Raise the play count and last-played date |

> **Note:** scrobbling only works if **"Scrobble from External Apps"** is turned on in Velvet's
> server settings. Last.fm and ListenBrainz must also be configured there. Sharesonic just fires the
> calls; Velvet silently drops them if this setting is disabled.

### Subsonic API (legacy / dormant)

Search moved to the native `/api/v1/db/search`, so these are no longer used in practice. They
remain only as a defensive fallback for songs carrying a Subsonic integer ID, which native search
no longer produces.

| Endpoint | Purpose |
|---|---|
| `search3` | Legacy full-text search (superseded by native `db/search`) |
| `scrobble` | Scrobble integer-ID songs (dormant) |

---

## Roadmap / known limitations

- No offline caching or download for offline playback
- No multiple server profiles
- No Android Auto support
- No Chromecast / DLNA casting
- Generic Subsonic server support (Navidrome, Airsonic...), planned post-v1

Contributions welcome. Open an issue before submitting a large PR.

---

## License

[GPL-3.0](LICENSE)
