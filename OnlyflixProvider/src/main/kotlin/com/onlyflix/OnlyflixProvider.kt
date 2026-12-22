package com.onlyflix

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TrailerData
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPage
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.network.WebViewResolver
import com.lagradost.nicehttp.JsonAsString
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.net.URI
import java.net.URLEncoder

class OnlyflixProvider : MainAPI() {
    override var mainUrl = "https://onlyflix.to"
    override var name = "OnlyFlix"
    override var lang = "en"

    override val hasMainPage = true
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    // ---------------- JSON models ----------------

    data class LinkData(
        @JsonProperty("id") val id: Int? = null,
        @JsonProperty("type") val type: String? = null
    )

    private data class PlayersResponse(
        @JsonProperty("success") val success: Boolean? = null,
        @JsonProperty("data") val data: PlayersData? = null
    )

    private data class PlayersData(
        @JsonProperty("players") val players: List<PlayerItem>? = null
    )

    private data class PlayerItem(
        @JsonProperty("url") val url: String? = null,
        @JsonProperty("name") val serverName: String? = null,
        @JsonProperty("quality") val quality: String? = null,
        @JsonProperty("language") val language: String? = null
    )

    private data class CinemetaResponse(
        @JsonProperty("meta") val meta: CinemetaMeta? = null
    )

    private data class CinemetaMeta(
        @JsonProperty("moviedb_id") val tmdbId: Int? = null
    )

    private data class WyzieSubtitle(
        @JsonProperty("display") val display: String? = null,
        @JsonProperty("language") val language: String? = null,
        @JsonProperty("url") val url: String? = null
    )

    private data class CinebyResolveResponse(
        @JsonProperty("ok") val ok: Boolean? = null,
        @JsonProperty("format") val format: String? = null,
        @JsonProperty("url") val url: String? = null,
        @JsonProperty("qualities") val qualities: List<CinebyQuality>? = null
    )

    private data class CinebyQuality(
        @JsonProperty("height") val height: Int? = null,
        @JsonProperty("label") val label: String? = null,
        @JsonProperty("url") val url: String? = null
    )

    private data class TvEpisodesResponse(
        @JsonProperty("success") val success: Boolean? = null,
        @JsonProperty("data") val data: TvEpisodesData? = null
    )

    private data class TvEpisodesData(
        @JsonProperty("seasons") val seasons: List<TvSeason>? = null
    )

    private data class TvSeason(
        @JsonProperty("season") val season: Int? = null,
        @JsonProperty("episodes") val episodes: List<TvEpisodeItem>? = null
    )

    private data class TvEpisodeItem(
        @JsonProperty("id") val id: Int? = null,
        @JsonProperty("title") val title: String? = null,
        @JsonProperty("permalink") val permalink: String? = null,
        @JsonProperty("season") val season: Int? = null,
        @JsonProperty("episode") val episode: Int? = null
    )

    // ---------------- Main page ----------------

    override val mainPage = mainPageOf(
        mainPage("$mainUrl/country/in/", "Tamil, Malayalam & Indian Cinema"),
        mainPage("$mainUrl/movies/", "Latest Movies"),
        mainPage("$mainUrl/series/", "Latest TV Shows"),
        mainPage("$mainUrl/genre/action/", "Action Movies"),
        mainPage("$mainUrl/genre/comedy/", "Comedy Movies"),
        mainPage("$mainUrl/genre/drama/", "Drama Movies"),
        mainPage("$mainUrl/genre/horror/", "Horror Movies"),
        mainPage("$mainUrl/genre/romance/", "Romance Movies"),
        mainPage("$mainUrl/genre/science-fiction/", "Sci-Fi Movies"),
        mainPage("$mainUrl/genre/thriller/", "Thriller Movies"),
        mainPage("$mainUrl/genre/animation/", "Animation Movies")
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = if (page <= 1) request.data else "${request.data}page/$page/"
        val doc = app.get(url).document
        val items = parseCards(doc)
        val hasNext = doc.select(".pagination a.page-link")
            .any { it.attr("href").contains("/page/${page + 1}/") }
        return newHomePageResponse(request.name, items, hasNext = hasNext)
    }

    // ---------------- Cards ----------------

    private fun parseCards(doc: Document): List<SearchResponse> {
        return doc.select("article.of-title-card-v2").mapNotNull { el ->
            val title = el.attr("data-title").ifBlank {
                el.selectFirst(".of-title-card-v2__title")?.text()?.trim().orEmpty()
            }
            if (title.isBlank()) return@mapNotNull null

            val url = el.attr("data-url").ifBlank {
                el.selectFirst("a[href]")?.attr("href").orEmpty()
            }
            if (url.isBlank()) return@mapNotNull null

            val kind = el.attr("data-ofa-kind")
            val isTv = kind.contains("tv", ignoreCase = true) || url.contains("/series/")
            val poster = el.selectFirst("img.of-title-card-v2__poster")?.let { img ->
                img.attr("data-src").ifBlank { img.attr("src") }
            }?.ifBlank { null }
            val year = el.attr("data-year").toIntOrNull()
            val score = Score.from10(el.attr("data-rating").ifBlank { null })

            if (isTv) {
                newTvSeriesSearchResponse(title, url, TvType.TvSeries) {
                    this.posterUrl = poster
                    this.year = year
                    this.score = score
                }
            } else {
                newMovieSearchResponse(title, url, TvType.Movie) {
                    this.posterUrl = poster
                    this.year = year
                    this.score = score
                }
            }
        }
    }

    // ---------------- Search ----------------

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val doc = app.get("$mainUrl/?s=$encoded").document
        return parseCards(doc)
    }

    // ---------------- Load ----------------

    override suspend fun load(url: String): LoadResponse {
        val doc = app.get(url).document
        val isTv = url.contains("/series/")

        val title = doc.selectFirst("h1.mb-4")?.text()?.trim().orEmpty()
            .ifBlank { doc.selectFirst(".player-poster__title")?.text()?.trim().orEmpty() }
        val poster = doc.selectFirst("img.movie-poster")?.attr("src")?.ifBlank { null }
        val backdrop = doc.selectFirst(".player-poster__art")?.attr("style")
            ?.let { style -> Regex("""url\(["']?(https?://[^"')]+)""").find(style)?.groupValues?.get(1) }
        val plot = doc.selectFirst(".movie-overview p")?.text()?.trim()?.ifBlank { null }
            ?: doc.selectFirst(".movie-overview")?.text()?.trim()?.ifBlank { null }
        val year = doc.infoValue("Release Year")?.filter { it.isDigit() }?.toIntOrNull()
            ?: doc.selectFirst(".player-poster__year")?.text()?.filter { it.isDigit() }?.toIntOrNull()
        val score = Score.from10(doc.selectFirst(".player-poster__rating-value")?.text()?.trim())
        val durationText = doc.infoValue("Runtime") ?: doc.infoValue("Episode Runtime")
        val duration = parseDurationMinutes(durationText)
        val genres = doc.infoLinks("Genre")
        val cast = doc.infoValue("Cast")
            ?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
        val contentRating = doc.infoValue("Rated")
        val logo = doc.selectFirst(".of-single-title-logo__img-fallback")?.attr("src")?.ifBlank { null }
        val trailerId = Regex("""youtube\.com/embed/([A-Za-z0-9_-]{6,})""")
            .find(doc.html())?.groupValues?.get(1)
        val recommendations = parseCards(doc).filter { it.url != url }.take(18)

        if (!isTv) {
            val frame = doc.selectFirst(".player-frame")
            val postId = frame?.attr("data-player-post-id")?.toIntOrNull()
            return newMovieLoadResponse(title, url, TvType.Movie, LinkData(postId, "movie")) {
                this.posterUrl = poster
                this.backgroundPosterUrl = backdrop
                this.logoUrl = logo
                this.year = year
                this.plot = plot
                this.score = score
                this.duration = duration
                this.tags = genres
                this.contentRating = contentRating
                this.actors = cast.map { ActorData(Actor(it)) }
                this.recommendations = recommendations
                trailerId?.let { trailers.add(TrailerData("https://www.youtube.com/watch?v=$it", null, false)) }
            }
        }

        val html = doc.html()
        val seriesId = Regex(""""seriesPostId":(\d+)""").find(html)?.groupValues?.get(1)
            ?: Regex(""""postId":(\d+)""").find(html)?.groupValues?.get(1)
            ?: doc.selectFirst(".player-frame")?.attr("data-player-post-id")?.ifBlank { null }
        val nonce = doc.selectFirst(".player-frame")?.attr("data-player-nonce")?.ifBlank { null }

        var episodes = fetchEpisodes(seriesId, nonce, url, title)
        if (episodes.isEmpty()) episodes = parseDomEpisodes(doc)

        return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
            this.posterUrl = poster
            this.backgroundPosterUrl = backdrop
            this.logoUrl = logo
            this.year = year
            this.plot = plot
            this.score = score
            this.duration = duration
            this.tags = genres
            this.contentRating = contentRating
            this.actors = cast.map { ActorData(Actor(it)) }
            this.recommendations = recommendations
            trailerId?.let { trailers.add(TrailerData("https://www.youtube.com/watch?v=$it", null, false)) }
        }
    }

    private suspend fun fetchEpisodes(
        seriesId: String?,
        nonce: String?,
        seriesUrl: String,
        seriesTitle: String
    ): List<Episode> {
        if (seriesId.isNullOrBlank()) return emptyList()
        return runCatching {
            val body = mutableMapOf(
                "action" to "of_home_hero_tv_episodes",
                "show_id" to seriesId
            )
            if (!nonce.isNullOrBlank()) body["nonce"] = nonce
            val text = app.post(
                "$mainUrl/wp-admin/admin-ajax.php",
                data = body,
                headers = mapOf("Referer" to seriesUrl)
            ).text
            val seasons = tryParseJson<TvEpisodesResponse>(text)?.data?.seasons.orEmpty()
            seasons.flatMap { season ->
                season.episodes.orEmpty().mapNotNull { ep ->
                    val epId = ep.id ?: return@mapNotNull null
                    newEpisode(LinkData(epId, "episode")) {
                        this.name = cleanEpisodeName(ep.title, seriesTitle)
                        this.season = ep.season ?: season.season
                        this.episode = ep.episode
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseDomEpisodes(doc: Document): List<Episode> {
        val selectedSeason = doc.selectFirst(".season-select option[selected]")
            ?.attr("value")?.toIntOrNull()
            ?: doc.selectFirst(".season-select option")?.attr("value")?.toIntOrNull()
        return doc.select(".episode-card-glass").mapNotNull { card ->
            val link = card.selectFirst("a.episode-watch-link")?.attr("href")
                ?.ifBlank { null } ?: return@mapNotNull null
            val epNum = Regex("""(\d+)""")
                .find(card.selectFirst(".episode-card-kicker")?.text().orEmpty())
                ?.groupValues?.get(1)?.toIntOrNull()
            newEpisode(link) {
                this.name = card.selectFirst(".episode-card-title")?.text()?.trim()
                this.season = selectedSeason
                this.episode = epNum
            }
        }
    }

    private fun cleanEpisodeName(raw: String?, seriesTitle: String): String? {
        if (raw.isNullOrBlank()) return null
        val clean = Parser.unescapeEntities(raw, true)
            .replace(Regex("""\s+"""), " ").trim()
        val segments = clean.split("–").map { it.trim() }.filter { it.isNotEmpty() }
        var candidate = when {
            segments.size >= 3 -> segments.drop(2).joinToString(" – ")
            segments.size == 2 -> segments.last()
            else -> clean
        }
        if (candidate.startsWith(seriesTitle, ignoreCase = true)) {
            candidate = candidate.substring(seriesTitle.length)
                .trim().trimStart('–', '-', ':').trim()
        }
        candidate = candidate.removeSuffix("…").removeSuffix("...").trim()
        return candidate.ifBlank { null }
    }

    // ---------------- Links ----------------

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val linkData = tryParseJson<LinkData>(data)
        var postId: String? = linkData?.id?.toString()
        var type: String? = linkData?.type

        if (postId.isNullOrBlank()) {
            if (!data.startsWith("http")) return false
            val doc = app.get(data).document
            val frame = doc.selectFirst(".player-frame") ?: return false
            postId = frame.attr("data-player-post-id").ifBlank { null } ?: return false
            type = frame.attr("data-player-content-type").ifBlank { "movie" }
        }

        val apiType = if (type.equals("episode", ignoreCase = true)) "episode" else "movie"
        val text = app.get(
            "$mainUrl/ofx-players/$postId?type=$apiType",
            headers = mapOf("Referer" to "$mainUrl/")
        ).text
        val players = tryParseJson<PlayersResponse>(text)?.data?.players.orEmpty()
            .filter { !it.url.isNullOrBlank() }
        if (players.isEmpty()) return false

        // Collect every playable link from every provider first, then emit them
        // best-quality-first (4K/2160p, then 1080p, 720p, ...), so a 4K stream
        // from any provider always wins over lower-quality ones.
        val collected = mutableListOf<ExtractorLink>()
        val collector: (ExtractorLink) -> Unit = { collected.add(it) }

        // Providers most likely to carry a 4K encode are attempted first;
        // the quality sort below makes the final order deterministic anyway.
        val orderedPlayers = players.sortedByDescending { player ->
            when {
                player.url?.contains("vidfast", ignoreCase = true) == true -> 2
                player.url?.contains("vpn84.xyz") == true -> 1
                else -> 0
            }
        }

        orderedPlayers.forEach { player ->
            val playerUrl = player.url ?: return@forEach
            if (playerUrl.contains("vidfast", ignoreCase = true)) {
                extractVidFast(playerUrl, subtitleCallback, collector)
            }
            if (playerUrl.contains("vpn84.xyz")) {
                extractCineby(playerUrl, collector)
            }
            loadExtractor(playerUrl, mainUrl, subtitleCallback, collector)
        }

        // Extra providers (the StreamFast fallback family) are true
        // fallbacks: they only run when VidFast/Cineby found nothing, so
        // normal loads stay fast. Built from the title's IMDb ID — plus a
        // TMDB ID via Cinemeta for the TMDB-only ones.
        if (collected.isEmpty()) {
            extractExtraProviders(players, apiType, collector)
        }

        if (collected.isNotEmpty()) {
            collected.sortedByDescending { it.quality }.forEach(callback)
            return true
        }

        // Best-effort fallback: surface the embeds themselves, best advertised
        // quality first, when no extractor matched anywhere.
        players
            .mapNotNull { player ->
                val playerUrl = player.url?.ifBlank { null } ?: return@mapNotNull null
                val quality = Regex("""(\d{3,4})\s*p""").find(player.quality ?: "")
                    ?.groupValues?.get(1)?.toIntOrNull() ?: Qualities.Unknown.value
                player to (playerUrl to quality)
            }
            .sortedByDescending { it.second.second }
            .forEach { (player, urlAndQuality) ->
                val (playerUrl, quality) = urlAndQuality
                val server = player.serverName?.ifBlank { null } ?: name
                callback(
                    newExtractorLink(server, server, playerUrl, ExtractorLinkType.VIDEO) {
                        referer = mainUrl
                        this.quality = quality
                    }
                )
            }
        return players.isNotEmpty()
    }

    /**
     * VidFast extractor — the 4K path.
     *
     * VidFast's streams sit behind an obfuscated "protection" flow that no
     * static extractor can follow for long. Instead we open the real player
     * (vRapid server preselected — it carries 2160p encodes) in a WebView,
     * intercept the signed master playlist request, then expand the master
     * into one link per variant (2160p/1080p/720p/480p). The signed CDN URLs
     * work over plain HTTP afterwards.
     */
    private suspend fun extractVidFast(
        embedUrl: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        // Subtitles come from VidFast's own wyzie service — a plain GET, no
        // WebView needed. They attach to whichever source the user plays.
        runCatching {
            val imdbId = Regex("""tt\d+""").find(embedUrl)?.value
            if (imdbId != null) {
                val tvMatch = Regex("""/tv/[^/]+/(\d+)/(\d+)""").find(embedUrl)
                val subUrl = buildString {
                    append("https://player.vidfast.vc/wyzie?id=").append(imdbId)
                    if (tvMatch != null) {
                        append("&season=").append(tvMatch.groupValues[1])
                        append("&episode=").append(tvMatch.groupValues[2])
                    }
                    append("&v=1")
                }
                val subs = tryParseJson<List<WyzieSubtitle>>(
                    app.get(subUrl, headers = mapOf("Referer" to "https://player.vidfast.vc/")).text
                ).orEmpty()
                subs.filter { !it.url.isNullOrBlank() }
                    .distinctBy { it.language ?: it.display }
                    .forEach { sub ->
                        subtitleCallback(
                            newSubtitleFile(
                                sub.display ?: sub.language ?: "Unknown",
                                sub.url!!
                            ) {
                                headers = mapOf("Referer" to "https://player.vidfast.vc/")
                            }
                        )
                    }
            }
        }

        return runCatching {
            val playerUrl = buildString {
                append(embedUrl.replaceFirst("vidfast.vc", "player.vidfast.vc"))
                append(if (embedUrl.contains("?")) "&" else "?")
                append("server=vRapid")
            }
            val playScript = """
                if (!window.__ofPlayTried) {
                  window.__ofPlayTried = true;
                  setTimeout(function () {
                    try {
                      document.querySelectorAll('video').forEach(function (v) {
                        v.muted = true;
                        var p = v.play();
                        if (p && p.catch) p.catch(function () {});
                      });
                      var b = document.querySelector('[data-vf-player] button, .vf-button, button');
                      if (b) b.click();
                    } catch (e) {}
                  }, 3000);
                }
            """.trimIndent()

            val resolver = WebViewResolver(
                interceptUrl = Regex("""master\.m3u8"""),
                userAgent = null,
                useOkhttp = false,
                script = playScript,
                timeout = 40_000L
            )
            val (request, _) = resolver.resolveUsingWebView(url = playerUrl, referer = mainUrl)
            val masterUrl = request?.url?.toString() ?: return@runCatching false

            val master = app.get(
                masterUrl,
                headers = mapOf("Referer" to "https://player.vidfast.vc/")
            ).text
            if (!master.contains("#EXTM3U")) return@runCatching false

            // Master playlist first: ExoPlayer adapts quality to the current
            // connection (2160p when bandwidth allows, lower instead of
            // buffering when it doesn't) and exposes all in-playlist tracks.
            callback(
                newExtractorLink(
                    "VidFast",
                    "VidFast Auto 4K",
                    masterUrl,
                    ExtractorLinkType.M3U8
                ) {
                    referer = "https://player.vidfast.vc/"
                    quality = 2160
                }
            )

            val lines = master.lines()
            var emitted = true
            for (i in lines.indices) {
                val line = lines[i].trim()
                if (!line.startsWith("#EXT-X-STREAM-INF")) continue
                val height = Regex("""RESOLUTION=\d+x(\d+)""").find(line)
                    ?.groupValues?.get(1)?.toIntOrNull()
                val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (next.isEmpty() || next.startsWith("#")) continue
                val variantUrl = runCatching {
                    URI(masterUrl).resolve(next).toString()
                }.getOrNull() ?: continue
                callback(
                    newExtractorLink(
                        "VidFast",
                        if (height != null) "VidFast ${height}p" else "VidFast",
                        variantUrl,
                        ExtractorLinkType.M3U8
                    ) {
                        referer = "https://player.vidfast.vc/"
                        quality = height ?: Qualities.Unknown.value
                    }
                )
                emitted = true
            }

            emitted
        }.getOrDefault(false)
    }

    private val playerPlayScript = """
        if (!window.__ofPlayTried) {
          window.__ofPlayTried = true;
          setTimeout(function () {
            try {
              document.querySelectorAll('video').forEach(function (v) {
                v.muted = true;
                var p = v.play();
                if (p && p.catch) p.catch(function () {});
              });
              var b = document.querySelector('[data-vf-player] button, .vf-button, button');
              if (b) b.click();
            } catch (e) {}
          }, 3000);
        }
    """.trimIndent()

    /** Providers tried, in order, after VidFast and Cineby. */
    private val extraProviderNames = listOf(
        "VidRock", "Cinezo", "VidZee", "VidGold", "Vidora", "VidRift", "CineLite"
    )

    private fun extraEmbedUrl(
        provider: String,
        imdbId: String,
        tmdbId: Int?,
        isTv: Boolean,
        season: Int?,
        episode: Int?
    ): String? {
        val s = season ?: 1
        val e = episode ?: 1
        return when (provider) {
            "VidRock" -> if (isTv) "https://vidrock.net/tv/$imdbId/$s/$e?autoplay=true&autonext=true"
                else "https://vidrock.net/movie/$imdbId?autoplay=true"
            "Cinezo" -> if (isTv) "https://player.cinezo.live/embed/tv/$imdbId/$s/$e?autoplay=true"
                else "https://player.cinezo.live/embed/movie/$imdbId?autoplay=true"
            "VidZee" -> if (isTv) "https://player.vidzee.wtf/embed/tv/$imdbId/$s/$e?autoplay=true&autonext=true"
                else "https://player.vidzee.wtf/embed/movie/$imdbId?autoplay=true"
            "VidGold" -> if (isTv) "https://player.vidgold.net/embed/tv/$imdbId/$s/$e?autoplay=true&autonext=true"
                else "https://player.vidgold.net/embed/movie/$imdbId?autoplay=true"
            "Vidora" -> if (isTv) "https://vidora.ac/tv/$imdbId/$s/$e?autoplay=true&nextbutton=true"
                else "https://vidora.ac/movie/$imdbId?autoplay=true"
            "VidRift" -> {
                val tmdb = tmdbId ?: return null
                if (isTv) "https://embed.vidrift.net/embed/tv/$tmdb/$s/$e?autoplay=1&autonext=1"
                else "https://embed.vidrift.net/embed/movie/$tmdb?autoplay=1"
            }
            "CineLite" -> if (isTv) "https://embed.cinelite.xyz/$imdbId/$s/$e"
                else "https://embed.cinelite.xyz/$imdbId"
            else -> null
        }
    }

    private suspend fun getTmdbId(imdbId: String, isTv: Boolean): Int? {
        return runCatching {
            val kind = if (isTv) "series" else "movie"
            val text = app.get("https://v3-cinemeta.strem.io/meta/$kind/$imdbId.json").text
            tryParseJson<CinemetaResponse>(text)?.meta?.tmdbId
        }.getOrNull()
    }

    private suspend fun extractExtraProviders(
        players: List<PlayerItem>,
        apiType: String,
        collector: (ExtractorLink) -> Unit
    ) {
        val urls = players.mapNotNull { it.url }
        val imdbId = urls.firstNotNullOfOrNull { url ->
            Regex("""tt\d+""").find(url)?.value
        } ?: return
        val isTv = apiType == "episode"
        var season: Int? = null
        var episode: Int? = null
        urls.firstNotNullOfOrNull { url ->
            Regex("""/tv/[^/]+/(\d+)/(\d+)""").find(url)
        }?.let {
            season = it.groupValues[1].toIntOrNull()
            episode = it.groupValues[2].toIntOrNull()
        }
        if (season == null) {
            urls.firstNotNullOfOrNull { url ->
                Regex("""/s(\d+)e(\d+)""").find(url)
            }?.let {
                season = it.groupValues[1].toIntOrNull()
                episode = it.groupValues[2].toIntOrNull()
            }
        }

        var tmdbId: Int? = null
        var tmdbLookedUp = false
        var successes = 0
        // Bounded cascade: first few providers only, stop at first success.
        for (provider in extraProviderNames.take(4)) {
            if (successes >= 1) break
            if (provider == "VidRift" && !tmdbLookedUp) {
                tmdbLookedUp = true
                tmdbId = getTmdbId(imdbId, isTv)
            }
            val embed = extraEmbedUrl(provider, imdbId, tmdbId, isTv, season, episode)
                ?: continue
            if (extractViaWebView(provider, embed, collector)) successes++
        }
    }

    /**
     * Generic WebView capture for the StreamFast-family players: open the
     * embed, intercept the first HLS playlist it requests, and expand it
     * (master -> per-quality variants; media playlist -> single link).
     */
    private suspend fun extractViaWebView(
        providerName: String,
        embedUrl: String,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        return runCatching {
            val resolver = WebViewResolver(
                interceptUrl = Regex("""\.m3u8(\?.*)?$"""),
                additionalUrls = listOf(Regex("""\.m3u8""")),
                userAgent = null,
                useOkhttp = false,
                script = playerPlayScript,
                timeout = 15_000L
            )
            val (request, extra) = resolver.resolveUsingWebView(url = embedUrl, referer = mainUrl)
            val candidates = (listOfNotNull(request) + extra)
                .map { it.url.toString() }
                .distinct()
                .sortedByDescending { it.contains("master", ignoreCase = true) }
            if (candidates.isEmpty()) return@runCatching false

            var emitted = false
            for (candidate in candidates.take(2)) {
                val text = runCatching {
                    app.get(candidate, headers = mapOf("Referer" to embedUrl)).text
                }.getOrNull() ?: continue
                if (!text.contains("#EXTM3U")) continue

                if (text.contains("#EXT-X-STREAM-INF")) {
                    val lines = text.lines()
                    for (i in lines.indices) {
                        val line = lines[i].trim()
                        if (!line.startsWith("#EXT-X-STREAM-INF")) continue
                        val height = Regex("""RESOLUTION=\d+x(\d+)""").find(line)
                            ?.groupValues?.get(1)?.toIntOrNull()
                        val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                        if (next.isEmpty() || next.startsWith("#")) continue
                        val variantUrl = runCatching {
                            URI(candidate).resolve(next).toString()
                        }.getOrNull() ?: continue
                        callback(
                            newExtractorLink(
                                providerName,
                                if (height != null) "$providerName ${height}p" else providerName,
                                variantUrl,
                                ExtractorLinkType.M3U8
                            ) {
                                referer = embedUrl
                                quality = height ?: Qualities.Unknown.value
                            }
                        )
                        emitted = true
                    }
                } else {
                    val quality = Regex("""(\d{3,4})p""").find(candidate)
                        ?.groupValues?.get(1)?.toIntOrNull() ?: Qualities.Unknown.value
                    callback(
                        newExtractorLink(providerName, providerName, candidate, ExtractorLinkType.M3U8) {
                            referer = embedUrl
                            this.quality = quality
                        }
                    )
                    emitted = true
                }
                if (emitted) break
            }
            emitted
        }.getOrDefault(false)
    }

    /**
     * Cineby (player.vpn84.xyz) extractor.
     *
     * The embed page carries `data-base`, `data-type`, `data-id`, `data-season`
     * and `data-episode` on the <html> tag. Its player resolves a direct stream
     * via `POST {base}/api/resolve` with that spec as JSON, returning an HLS
     * (or MP4) URL plus quality variants. We replay the exact same call.
     */
    private suspend fun extractCineby(
        embedUrl: String,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        return runCatching {
            val doc = app.get(embedUrl, headers = mapOf("Referer" to "$mainUrl/")).document
            val root = doc.selectFirst("html") ?: return@runCatching false
            val basePath = root.attr("data-base")
            val type = root.attr("data-type").ifBlank { "r2" }
            val id = root.attr("data-id")
            if (id.isBlank()) return@runCatching false
            val season = root.attr("data-season").toIntOrNull() ?: 0
            val episode = root.attr("data-episode").toIntOrNull() ?: 0

            val uri = URI(embedUrl)
            val origin = buildString {
                append(uri.scheme).append("://").append(uri.host)
                if (uri.port != -1) append(":").append(uri.port)
            }

            val payload = """{"type":"$type","id":"$id","season":$season,"episode":$episode,"index":0}"""
            val text = app.post(
                "$origin$basePath/api/resolve",
                headers = mapOf("Referer" to embedUrl, "Origin" to origin),
                json = JsonAsString(payload)
            ).text

            val res = tryParseJson<CinebyResolveResponse>(text) ?: return@runCatching false
            if (res.ok != true) return@runCatching false

            val linkType = if (res.format.equals("mp4", ignoreCase = true)) {
                ExtractorLinkType.VIDEO
            } else {
                ExtractorLinkType.M3U8
            }
            val qualities = res.qualities.orEmpty().filter { !it.url.isNullOrBlank() }
            val links = if (qualities.isNotEmpty()) {
                qualities
            } else {
                listOf(CinebyQuality(null, null, res.url))
            }

            var any = false
            links.forEach { quality ->
                val linkUrl = quality.url?.ifBlank { null } ?: return@forEach
                callback(
                    newExtractorLink(
                        "Cineby",
                        listOf("Cineby", quality.label).filterNotNull().joinToString(" "),
                        linkUrl,
                        linkType
                    ) {
                        referer = origin
                        this.quality = quality.height ?: Qualities.Unknown.value
                    }
                )
                any = true
            }
            any
        }.getOrDefault(false)
    }

    // ---------------- Helpers ----------------

    private fun Document.infoValue(label: String): String? {
        val row = select(".movie-info-row").firstOrNull { element ->
            element.selectFirst(".movie-info-label")?.text()?.trim()?.trimEnd(':')
                ?.equals(label, ignoreCase = true) == true
        } ?: return null
        return row.selectFirst(".movie-info-value")?.text()?.trim()?.ifBlank { null }
    }

    private fun Document.infoLinks(label: String): List<String> {
        val row = select(".movie-info-row").firstOrNull { element ->
            element.selectFirst(".movie-info-label")?.text()?.trim()?.trimEnd(':')
                ?.equals(label, ignoreCase = true) == true
        } ?: return emptyList()
        return row.select(".movie-info-value a")
            .map { it.text().trim() }
            .filter { it.isNotBlank() }
    }

    private fun parseDurationMinutes(text: String?): Int? {
        if (text.isNullOrBlank()) return null
        val hours = Regex("""(\d+)\s*h""").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val minutes = Regex("""(\d+)\s*m""").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val total = hours * 60 + minutes
        return if (total > 0) total else text.filter { it.isDigit() }.toIntOrNull()
    }
}
