package com.onetamilmv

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
import java.net.URI
import java.net.URLEncoder

/**
 * 1TamilMV runs on Invision Community (IP.Board). Releases are forum topics;
 * the first post carries the poster, release info and the watch/download
 * links (file hosts that CloudStream extractors resolve).
 */
class OneTamilMvProvider : MainAPI() {
    override var mainUrl = "https://www.1tamilmv.de"
    override var name = "1TamilMV"
    override var lang = "ta"

    override val hasMainPage = true
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    override val mainPage = mainPageOf(
        mainPage("$mainUrl/", "Latest Tamil Releases"),
        mainPage("$mainUrl/search/?q=malayalam&type=forums_topic", "Malayalam Movies"),
        mainPage("$mainUrl/search/?q=telugu&type=forums_topic", "Telugu Movies")
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        // The homepage widgets list the newest topics; forum-style paging of
        // the widget is not available, so only page 1 carries items.
        if (page > 1) return newHomePageResponse(request.name, emptyList(), hasNext = false)
        val doc = runCatching { app.get(request.data).document }.getOrNull()
            ?: return newHomePageResponse(request.name, emptyList(), hasNext = false)
        val items = parseTopics(doc)
        return newHomePageResponse(request.name, items, hasNext = false)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val doc = runCatching {
            app.get("$mainUrl/search/?q=$encoded&type=forums_topic").document
        }.getOrNull() ?: return emptyList()
        val results = parseTopics(doc)
        if (results.isNotEmpty()) return results

        // Fallback: filter the homepage's latest topics by the query words.
        val home = runCatching { app.get("$mainUrl/").document }.getOrNull()
            ?: return emptyList()
        val words = query.lowercase().split(Regex("""\s+""")).filter { it.length > 2 }
        return parseTopics(home).filter { item ->
            words.any { word -> item.name.lowercase().contains(word) }
        }
    }

    // ---------------- Topics ----------------

    private fun parseTopics(doc: Document): List<SearchResponse> {
        val seen = mutableSetOf<String>()
        val results = mutableListOf<SearchResponse>()
        doc.select("a[href*=/topic/]").forEach { anchor ->
            val href = abs(anchor.attr("href"), mainUrl) ?: return@forEach
            if (!seen.add(href.substringBefore("?"))) return@forEach
            val rawTitle = anchor.attr("title").ifBlank { anchor.text() }.trim()
            if (rawTitle.length < 4) return@forEach
            // Skip navigation/profile-ish anchors that also contain /topic/.
            if (rawTitle.equals("topic", ignoreCase = true)) return@forEach

            val year = Regex("""\((\d{4})\)""").find(rawTitle)?.groupValues?.get(1)?.toIntOrNull()
            val title = rawTitle
                .replace(Regex("""\s*\(\d{4}\)"""), "")
                .replace(Regex("""\[(.*?)\]"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .ifBlank { rawTitle }
            val poster = anchor.selectFirst("img")?.let { img ->
                abs(img.attr("src"), mainUrl)
            } ?: anchor.parent()?.selectFirst("img")?.let { img ->
                abs(img.attr("src"), mainUrl)
            }
            val isTv = Regex("""(?i)season|episode|\bE\s?\d{1,2}\b|web series""")
                .containsMatchIn(rawTitle)

            results.add(
                if (isTv) {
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
            )
        }
        return results
    }

    // ---------------- Load ----------------

    override suspend fun load(url: String): LoadResponse {
        val doc = app.get(url).document
        val rawTitle = doc.selectFirst("h1.ipsType_pageTitle")?.text()?.trim().orEmpty()
            .ifBlank { doc.selectFirst("h1")?.text()?.trim().orEmpty() }
            .ifBlank { doc.title().trim() }
        val year = Regex("""\((\d{4})\)""").find(rawTitle)?.groupValues?.get(1)?.toIntOrNull()
        val title = rawTitle
            .replace(Regex("""\s*\(\d{4}\)"""), "")
            .replace(Regex("""\[(.*?)\]"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .ifBlank { rawTitle }

        val post = doc.selectFirst("article.cPost, .cPost, .ipsComment")
        val content = post?.selectFirst(
            "[data-role=commentContent], .ipsType_richText, .ipsContained, .cPost_contentWrap"
        ) ?: post ?: doc

        val poster = content.select("img")
            .mapNotNull { img -> abs(img.attr("src"), url) }
            .firstOrNull { src ->
                !src.contains("avatar", ignoreCase = true) &&
                    !src.contains("emoticon", ignoreCase = true)
            }
        val plot = content.text().trim()
            .replace(Regex("""\s+"""), " ")
            .take(600)
            .ifBlank { null }

        val links = extractPostLinks(content, url)

        // Group per-episode links when the post labels them.
        val episodeLinks = links.mapNotNull { (href, label) ->
            val match = Regex("""(?i)S(\d{1,2})E(\d{1,3})|(?:episode|ep)\s?(\d{1,3})""")
                .find(label) ?: return@mapNotNull null
            val season = match.groupValues[1].toIntOrNull() ?: 1
            val episode = (match.groupValues[2].ifBlank { match.groupValues[3] })
                .toIntOrNull() ?: return@mapNotNull null
            Triple(href, season, episode)
        }.distinctBy { it.first }

        if (episodeLinks.size > 1) {
            val episodes = episodeLinks.map { (href, season, episode) ->
                newEpisode(href) {
                    this.season = season
                    this.episode = episode
                }
            }
            return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
                this.posterUrl = poster
                this.year = year
                this.plot = plot
            }
        }

        return newMovieLoadResponse(title, url, TvType.Movie, url) {
            this.posterUrl = poster
            this.year = year
            this.plot = plot
        }
    }

    private fun extractPostLinks(content: org.jsoup.nodes.Element, base: String): List<Pair<String, String>> {
        val excludedHosts = listOf(
            "facebook.com", "twitter.com", "x.com", "instagram.com",
            "youtube.com", "youtu.be", "t.me", "telegram"
        )
        val seen = mutableSetOf<String>()
        return content.select("a[href]").mapNotNull { anchor ->
            val href = abs(anchor.attr("href"), base) ?: return@mapNotNull null
            if (href.startsWith("magnet:")) return@mapNotNull null
            val host = runCatching { URI(href).host.orEmpty() }.getOrDefault("")
            if (host.isBlank()) return@mapNotNull null
            val siteHost = runCatching { URI(mainUrl).host.orEmpty() }.getOrDefault("")
            if (host.isNotBlank() && host == siteHost) return@mapNotNull null
            if (excludedHosts.any { host.contains(it) }) return@mapNotNull null
            if (Regex("""(?i)\.(jpg|jpeg|png|gif|webp|zip|rar)$""").containsMatchIn(href)) {
                return@mapNotNull null
            }
            if (!seen.add(href)) return@mapNotNull null
            href to anchor.text().trim()
        }
    }

    // ---------------- Links ----------------

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val linkUrls: List<String> = if (data.contains("/topic/")) {
            val doc = runCatching { app.get(data).document }.getOrNull() ?: return false
            val post = doc.selectFirst("article.cPost, .cPost, .ipsComment")
            val content = post?.selectFirst(
                "[data-role=commentContent], .ipsType_richText, .ipsContained, .cPost_contentWrap"
            ) ?: post ?: doc
            extractPostLinks(content, data).map { it.first }
        } else {
            listOf(data)
        }

        val collected = mutableListOf<ExtractorLink>()
        val collector: (ExtractorLink) -> Unit = { collected.add(it) }

        linkUrls.distinct().forEach { link ->
            if (Regex("""(?i)\.(mp4|m3u8)(\?|$)""").containsMatchIn(link)) {
                collector(
                    newExtractorLink(name, name, link,
                        if (link.contains(".m3u8", ignoreCase = true)) {
                            ExtractorLinkType.M3U8
                        } else {
                            ExtractorLinkType.VIDEO
                        }) {
                        referer = mainUrl
                        quality = qualityFromUrl(link)
                    }
                )
            } else {
                loadExtractor(link, mainUrl, subtitleCallback, collector)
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
        if (clean.startsWith("data:") || clean.startsWith("javascript:") || clean.startsWith("#")) {
            return null
        }
        return runCatching { URI(base).resolve(clean).toString() }.getOrNull()
    }
}
