# OnlyFlix for CloudStream

[![Build](https://github.com/albinchristo14/Onlyflix/actions/workflows/build.yml/badge.svg)](https://github.com/albinchristo14/Onlyflix/actions)
![CloudStream](https://img.shields.io/badge/CloudStream-Extension-7c3aed)
![4K](https://img.shields.io/badge/4K-2160p-black)
![Tamil](https://img.shields.io/badge/Tamil-Malayalam-red)

**Your cinema, in your pocket.** Hollywood blockbusters in true 4K, Tamil and Malayalam
releases front and center, complete TV series with every season and episode — all inside
CloudStream, no browser, no tabs, no hunting for working links.

If you watch in Tamil or Malayalam, this repo puts your cinema first: a dedicated
Indian cinema row tops the OnlyFlix home, plus two full providers just for Tamil,
Malayalam, Telugu and Hindi releases.

## Get it in 30 seconds

1. In CloudStream: **Settings → Extensions → Add repository**
2. Paste:
   ```
   https://raw.githubusercontent.com/albinchristo14/Onlyflix/main/Onlyflix.json
   ```
3. Install **OnlyFlix**, **TamilYogi**, **1TamilMV** — done. Updates arrive automatically.

## What's inside

### OnlyFlix — the flagship
Hollywood + world cinema from [onlyflix.to](https://onlyflix.to/), with Indian cinema
pinned to the top of the home screen.

- **True 4K that doesn't buffer** — VidFast's 2160p served as an adaptive stream.
  It holds 4K when your connection allows and steps down instead of stalling.
- **Subtitles included** — multi-language subs for movies and episodes.
- **Every season, every episode** — series pages load the complete episode list,
  not just the season the site shows first.
- **9 backup servers per title** — VidFast, Cineby plus the StreamFast fallback
  family (VidRock, Cinezo, VidZee, VidGold, Vidora, …). If one server is down,
  the next one plays. Best quality always lists first.
- **Rich details** — posters, backdrops, plot, IMDb score, runtime, genres,
  cast, trailers and recommendations.

### TamilYogi — Tamil-first
Tamil movies, dubbed movies and web series from TamilYogi. Latest releases and
genre rows, full search, direct episode and movie playback.

### 1TamilMV — South cinema hub
Tamil, Malayalam, Telugu and Hindi HD releases from 1TamilMV, with dedicated
Malayalam and Telugu rows alongside the latest Tamil releases.

> TamilYogi and 1TamilMV are VPN-only in some regions and rotate domains often.
> If a domain stops working, it is a one-line fix — see below.

## Tips for the best experience

- **For 4K:** pick the source named *VidFast Auto 4K*. Give it a few extra
  seconds on first load — it boots the real player to unlock the signed stream.
- **If a title buffers:** your connection can't hold 2160p right now. The Auto
  source will step down by itself, or pick a pinned 1080p source.
- **If a source fails:** just try the next one in the list — that's what the
  backups are for.
- **Missing Tamil/Malayalam title?** Search it by name. New releases land on
  TamilYogi and 1TamilMV first.

## For contributors

Provider sources live here:

- `OnlyflixProvider/src/main/kotlin/com/onlyflix/OnlyflixProvider.kt`
- `TamilYogiProvider/src/main/kotlin/com/tamilyogi/TamilYogiProvider.kt`
- `OneTamilMvProvider/src/main/kotlin/com/onetamilmv/OneTamilMvProvider.kt`

**Domain rotation** (common for the Tamil providers): change the single
`mainUrl` line at the top of the provider file, bump `version` in that
module's `build.gradle.kts`, push — GitHub Actions rebuilds and republishes
automatically.

**How it works, briefly:** listings and details are parsed from each site's own
pages; OnlyFlix episodes come from the site's own episode endpoint; stream
servers come from the site's player endpoint; VidFast 4K is captured from the
real player via a WebView and served adaptive; the rest resolve through
CloudStream extractors.

**Build locally** (JDK 17 + Android SDK):
```bash
./gradlew make makePluginsJson
```

Found a broken title or domain? [Open an issue](https://github.com/albinchristo14/Onlyflix/issues)
with the title name and which source you tried — that's the fastest way to get it fixed.

If this saves you a movie night, leave a star. Enjoy the show.
