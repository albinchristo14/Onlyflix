# OnlyFlix — CloudStream Extensions

CloudStream providers for [OnlyFlix](https://onlyflix.to/), TamilYogi and 1TamilMV.

- **OnlyFlix** — watch free HD movies & TV shows online (onlyflix.to)
- **TamilYogi** — Tamil movies, dubbed movies & web series (tamilyogi.training)
- **1TamilMV** — Tamil, Telugu, Malayalam & Hindi HD releases (1tamilmv.de)

Browse the latest movies and series, search the full catalog, open a title for its
overview, ratings, cast and trailer, pick an episode, and stream it — all inside
CloudStream, no browser needed.

## Install in CloudStream

1. Open CloudStream → **Settings → Extensions → Add repository**
2. Paste this URL:

   ```
   https://raw.githubusercontent.com/albinchristo14/Onlyflix/main/Onlyflix.json
   ```

3. Install **OnlyFlix** from the repository list, then find it on the home tab.

> The plugin file itself is built by GitHub Actions and published to the `builds`
> branch (`plugins.json` + `.cs3`). The URL above only points CloudStream at it.

## What works

| Feature | Status |
|---|---|
| Home categories (Latest Movies / TV Shows + genre rows, with paging) | Working |
| Search (movies + TV shows) | Working |
| Movie & series details (poster, backdrop, plot, year, IMDb score, runtime, genres, cast, content rating) | Working |
| Trailers (YouTube) | Working |
| Recommendations ("These movies may interest you") | Working |
| All seasons & episodes per series | Working |
| Playback — VidFast server (up to 4K/2160p, incl. 1080p/720p/480p) | Working |
| Playback — Cineby server (direct HLS, 1080p/720p) | Working |
| Playback — other servers (Nontongo / CDNM …) | Best-effort — see note below |

**Playback note:** OnlyFlix serves video through third-party embed players.
VidFast is the 4K path: its vRapid server carries 2160p encodes, and the
provider runs the real player in a WebView, captures the signed master
playlist, and serves it as an adaptive "VidFast Auto 4K" source (plus pinned
2160p/1080p/720p/480p variants). The adaptive source adjusts quality to your
connection instead of buffering on a fixed 2160p stream, and subtitles are
loaded from VidFast's own subtitle service for movies and episodes. Cineby is the fast
fallback: the provider replays the player's own resolve call and plays the
direct HLS stream it returns. For the remaining servers (Nontongo, CDNM, …)
the provider asks the site for the current server list for the exact
movie/episode you picked and hands each embed to CloudStream's extractors;
servers with a matching extractor play directly, and the rest are listed as
fallback sources with their advertised quality.

All sources are served best-quality-first (4K/2160p, then 1080p, 720p, …)
across every provider, so whenever any provider carries a 4K encode it is
the first source listed and the one that plays by default.

## TamilYogi & 1TamilMV notes

- **TamilYogi** (`TamilYogiProvider`) browses the site's latest posts and
  category pages, searches with `/?s=`, and plays through the embed iframe on
  each title page (direct MP4/HLS links are pulled from the embed, best
  quality first).
- **1TamilMV** (`OneTamilMvProvider`) reads the forum's latest release topics,
  searches forum topics, and resolves the watch/download host links in the
  first post of each topic through CloudStream's extractors.

Both sites are reachable only through a VPN in some regions and rotate
domains often. When a domain changes, update the single `mainUrl` line at the
top of the provider file, bump its `version` in its `build.gradle.kts`, and
push — GitHub Actions republishes automatically:

- `TamilYogiProvider/src/main/kotlin/com/tamilyogi/TamilYogiProvider.kt`
- `OneTamilMvProvider/src/main/kotlin/com/onetamilmv/OneTamilMvProvider.kt`

## How it works

- Listings, search and details are parsed from the site's own pages
  (`article.of-title-card-v2` cards are shared by every archive/search page).
- Episodes come from the same `admin-ajax.php` call the website makes
  (`of_home_hero_tv_episodes`), so every season shows up, not just the one the
  page renders first.
- Stream servers come from the site's player endpoint
  `GET /ofx-players/{postId}?type=movie|episode` — the same endpoint the site's
  player uses — so the servers you see are the servers the site would offer.

## Building

### With GitHub Actions (recommended)

Pushing to `main`/`master` runs `.github/workflows/build.yml`, which builds the
plugin and force-publishes `OnlyflixProvider.cs3` + `plugins.json` to the
`builds` branch.

One-time setup — the workflow expects a `builds` branch to exist:

```bash
git checkout --orphan builds
git rm -rf .
git commit --allow-empty -m "init builds"
git push origin builds
git checkout main
```

### Locally

Requires JDK 17 and the Android SDK:

```bash
./gradlew OnlyflixProvider:make makePluginsJson
```

The built plugin lands in `OnlyflixProvider/build/` and the plugin list in
`build/plugins.json`.

## Disclaimer

This extension works like an ordinary browser: it fetches pages and video files
from the internet and does not host any content. The content it can access is
hosted by the websites it browses, not by this repository or the CloudStream
app. Any intellectual-property concerns should be directed at the actual file
hosts. Use at your own responsibility under your local laws.
