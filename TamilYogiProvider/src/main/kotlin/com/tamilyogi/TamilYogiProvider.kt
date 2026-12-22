package com.tamilyogi

import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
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
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder

class TamilYogiProvider : MainAPI() {
    override var mainUrl = "https://tamilyogi.training"
    override var name = "TamilYogi"
    override var lang = "ta"

    override val hasMainPage = true
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    override val mainPage = mainPageOf(
        mainPage("$mainUrl/", "Latest Tamil Movies"),
        mainPage("$mainUrl/category/tamilyogi-full-movie-online/", "New Movies"),
        mainPage("$mainUrl/category/tamil-hd-movies/", "HD Movies"),
        mainPage("$mainUrl/category/tamilyogi-dubbed-movies-online/", "Dubbed Movies"),
        mainPage("$mainUrl/category/tamil-web-series/", "Web Series")
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = if (page <= 1) request.data else "${request.data}page/$page/"
        val doc = runCatching { app.get(url).document }.getOrNull()
            ?: return newHomePageResponse(request.name, emptyList(), hasNext = false)
        val items = parseCards(doc)
        return newHomePageResponse(request.name, items, hasNext = items.isNotEmpty())
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val doc = runCatching { app.get("$mainUrl/?s=$encoded").document }.getOrNull()
            ?: return emptyList()
        return parseCards(doc)
    }

    // ---------------- Cards ----------------

    private fun parseCards(doc: Document): List<SearchResponse> {
        val primary = doc.select("ul li").mapNotNull { it.toSearchResult() }
        if (primary.isNotEmpty()) return primary.distinctBy { it.url }

        // Generic fallback: any anchor wrapping a poster image.
        val seen = mutableSetOf<String>()
        return doc.select("a[href]").mapNotNull { anchor ->
            val img = anchor.selectFirst("img") ?: return@mapNotNull null
            val href = abs(anchor.attr("href"), mainUrl) ?: return@mapNotNull null
            if (!seen.add(href)) return@mapNotNull null
            val rawTitle = anchor.attr("title").ifBlank {
                img.attr("alt").ifBlank { anchor.text() }
            }.trim()
            if (rawTitle.length < 3) return@mapNotNull null
            val poster = abs(img.attr("data-src").ifBlank { img.attr("src") }, mainUrl)
            buildResult(rawTitle, href, poster)
        }
    }

    private fun Element.toSearchResult(): SearchResponse? {
        val coverLink = selectFirst("div.cover a[href]") ?: selectFirst("a[href]") ?: return null
        val rawTitle = coverLink.attr("title").ifBlank {
            selectFirst("div.cover a")?.text()?.ifBlank { null }
                ?: selectFirst("h2, h3, .title")?.text()
                ?: coverLink.text()
        }?.trim().orEmpty()
        if (rawTitle.length < 3) return null
        val href = abs(coverLink.attr("href"), mainUrl) ?: return null
        val poster = selectFirst("img")?.let { img ->
            abs(img.attr("data-src").ifBlank { img.attr("src") }, mainUrl)
        }
        return buildResult(rawTitle, href, poster)
    }

    private fun buildResult(rawTitle: String, href: String, poster: String?): SearchResponse {
        val year = Regex("""\((\d{4})\)""").find(rawTitle)?.groupValues?.get(1)?.toIntOrNull()
        val title = rawTitle
            .replace(Regex("""\s*\(\d{4}\)"""), "")
            .replace(Regex("""(?i)\b(HDRip|HD|HQ|DVDRip|PreDVD|CAM|TC|Watch Online|Full Movie)\b"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .ifBlank { rawTitle }
        val isTv = Regex("""(?i)\bE\s?\d{1,2}\b|season|episode|web series""").containsMatchIn(rawTitle)
            || href.contains("series", ignoreCase = true)
        return if (isTv) {
            newTvSeriesSearchResponse(title, href, TvType.TvSeries) {
                this.posterUrl = poster
                this.year = year
            }
        } else {
            newMovieSearchResponse(title, href, TvType.Movie) {
                this.posterUrl = poster
                this.year = year
            }
        }
    }

    // ---------------- Load ----------------

    override suspend fun load(url: String): LoadResponse {
        val doc = app.get(url).document
        val rawTitle = doc.selectFirst("#content h1 a")?.attr("title")?.trim().orEmpty()
            .ifBlank { doc.selectFirst("h1")?.text()?.trim().orEmpty() }
            .ifBlank {
                doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim().orEmpty()
            }
        val year = Regex("""\((\d{4})\)""").find(rawTitle)?.groupValues?.get(1)?.toIntOrNull()
        val title = rawTitle
            .replace(Regex("""\s*\(\d{4}\)"""), "")
            .replace(Regex("""(?i)\b(HDRip|HD|HQ|DVDRip|PreDVD|CAM|TC|Watch Online|Full Movie)\b"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .ifBlank { rawTitle }
        val poster = doc.selectFirst("meta[property=og:image]")?.attr("content")
            ?.let { abs(it, url) }
            ?: doc.selectFirst("#content img, .entry-content img, article img")
                ?.let { abs(it.attr("src"), url) }
        val plot = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()
            ?.ifBlank { null }
        val recommendations = parseCards(doc).filter { it.url != url }.take(18)

        // Episode/server links point at per-episode pages or embeds.
        val episodeLinks = doc.select("a[href]").mapNotNull { anchor ->
            val text = anchor.text().trim()
            val href = abs(anchor.attr("href"), url) ?: return@mapNotNull null
            if (href == url) return@mapNotNull null
            val epMatch = Regex("""(?i)(?:episode|ep)\s?(\d{1,3})""").find(text)
            if (epMatch == null && !text.contains("server", ignoreCase = true)) {
                return@mapNotNull null
            }
            Triple(href, text, epMatch?.groupValues?.get(1)?.toIntOrNull())
        }.distinctBy { it.first }

        if (episodeLinks.size > 1) {
            val episodes = episodeLinks.map { (href, text, epNum) ->
                newEpisode(href) {
                    this.name = text.ifBlank { null }
                    this.episode = epNum
                }
            }
            return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
                this.posterUrl = poster
                this.year = year
                this.plot = plot
                this.recommendations = recommendations
            }
        }

        return newMovieLoadResponse(title, url, TvType.Movie, url) {
            this.posterUrl = poster
            this.year = year
            this.plot = plot
            this.recommendations = recommendations
        }
    }

    // ---------------- Links ----------------

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val doc = runCatching { app.get(data).document }.getOrNull() ?: return false

        val collected = mutableListOf<ExtractorLink>()
        val collector: (ExtractorLink) -> Unit = { collected.add(it) }

        val embedUrls = doc.select("div.entry iframe[src], .entry-content iframe[src], iframe[src], iframe[data-src]")
            .mapNotNull { iframe ->
                abs(iframe.attr("src").ifBlank { iframe.attr("data-src") }, data)
            }
            .filter { !it.contains("youtube", ignoreCase = true) }
            .distinct()

        embedUrls.forEach { embed ->
            if (Regex("""(?i)\.(mp4|m3u8)(\?|$)""").containsMatchIn(embed)) {
                collector(
                    newExtractorLink(name, name, embed,
                        if (embed.contains(".m3u8", ignoreCase = true)) {
                            ExtractorLinkType.M3U8
                        } else {
                            ExtractorLinkType.VIDEO
                        }) {
                        referer = mainUrl
                        quality = qualityFromUrl(embed)
                    }
                )
            } else {
                loadExtractor(embed, mainUrl, subtitleCallback, collector)
            }

            // The embed page usually carries direct file URLs in its scripts.
            runCatching {
                val embedDoc = app.get(embed, headers = mapOf("Referer" to "$mainUrl/")).document
                val html = embedDoc.html()
                Regex("""https?://[^\s"'<>]+\.(?:mp4|m3u8)(?:\?[^\s"'<>]*)?""")
                    .findAll(html)
                    .map { it.value }
                    .distinct()
                    .forEach { direct ->
                        collector(
                            newExtractorLink(name, name, direct,
                                if (direct.contains(".m3u8", ignoreCase = true)) {
                                    ExtractorLinkType.M3U8
                                } else {
                                    ExtractorLinkType.VIDEO
                                }) {
                                referer = embed
                                quality = qualityFromUrl(direct)
                            }
                        )
                    }
            }
        }

        if (collected.isEmpty()) return false
        collected.distinctBy { it.url }
            .sortedByDescending { it.quality }
            .forEach(callback)
        return true
    }

    // ---------------- Helpers ----------------

    private fun qualityFromUrl(url: String): Int {
        val lower = url.lowercase()
        return when {
            "2160" in lower || "4k" in lower -> 2160
            "1080" in lower -> 1080
            "720" in lower -> 720
            "480" in lower -> 480
            "360" in lower -> 360
            "240" in lower -> 240
            else -> Qualities.Unknown.value
        }
    }

    private fun abs(url: String?, base: String): String? {
        val clean = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (clean.startsWith("data:") || clean.startsWith("javascript:")) return null
        return runCatching { URI(base).resolve(clean).toString() }.getOrNull()
    }
}
