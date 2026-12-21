package com.deadshot.ai.core.research

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class CreatorLiveTrend(
    val title: String,
    val region: String,
    val approximateTraffic: String,
    val publishedAtEpochMillis: Long?,
    val sourceUrl: String
)

data class CreatorCompetitorUpload(
    val channelId: String,
    val channelName: String,
    val title: String,
    val videoId: String,
    val publishedAtEpochMillis: Long?,
    val videoUrl: String
)

data class CreatorLiveIntelligenceReport(
    val trends: List<CreatorLiveTrend>,
    val competitorUploads: List<CreatorCompetitorUpload>,
    val regionFailures: Map<String, String>,
    val competitorFailures: Map<String, String>,
    val fetchedAtEpochMillis: Long
) {
    fun topicCandidates(): List<CreatorTopicCandidate> {
        val grouped = trends.groupBy { it.title.trim().lowercase(Locale.ROOT) }
        return grouped.values.mapNotNull { entries ->
            val first = entries.firstOrNull() ?: return@mapNotNull null
            val traffic = entries.maxOfOrNull { trafficTier(it.approximateTraffic) } ?: 0
            val fresh = entries.mapNotNull { it.publishedAtEpochMillis }
                .maxOrNull()?.let { ageMinutes ->
                    val age = ((fetchedAtEpochMillis - ageMinutes).coerceAtLeast(0L) / 60_000L)
                    when {
                        age < 60 -> 20
                        age < 360 -> 15
                        age < 1_440 -> 10
                        else -> 4
                    }
                } ?: 0
            val regionSignal = (entries.map { it.region }.distinct().size * 8).coerceAtMost(24)
            val score = (traffic + fresh + regionSignal).coerceIn(0, 100)
            CreatorTopicCandidate(
                title = first.title,
                score = score,
                regions = entries.map { it.region }.distinct(),
                traffic = entries.maxByOrNull { trafficTier(it.approximateTraffic) }?.approximateTraffic.orEmpty(),
                newestAtEpochMillis = entries.mapNotNull { it.publishedAtEpochMillis }.maxOrNull()
            )
        }.sortedByDescending { it.score }
    }

    private fun trafficTier(value: String): Int {
        val number = Regex("([0-9]+(?:\\.[0-9]+)?)([KkMm]?)").find(value)?.groupValues ?: return 0
        val amount = number.getOrNull(1)?.toDoubleOrNull() ?: return 0
        val multiplier = when (number.getOrNull(2)?.uppercase()) { "M" -> 1_000_000.0; "K" -> 1_000.0; else -> 1.0 }
        val total = amount * multiplier
        return when {
            total >= 1_000_000 -> 40
            total >= 100_000 -> 34
            total >= 50_000 -> 30
            total >= 10_000 -> 25
            total >= 5_000 -> 20
            total >= 1_000 -> 15
            total >= 200 -> 10
            total > 0 -> 5
            else -> 0
        }
    }
}

data class CreatorTopicCandidate(
    val title: String,
    val score: Int,
    val regions: List<String>,
    val traffic: String,
    val newestAtEpochMillis: Long?
)

/**
 * Free live intelligence adapters based on Google Trends public RSS and YouTube channel RSS.
 * RSS exposes only limited top trends and recent uploads; it does not expose reliable views,
 * impressions, retention, growth rates or full competitor-channel analytics.
 */
class CreatorLiveIntelligenceRepository {
    fun fetchReport(
        regions: List<String> = listOf("US", "GB", "IN", "AU", "CA"),
        competitorChannelIds: List<String> = emptyList(),
        checkActive: () -> Unit = {}
    ): CreatorLiveIntelligenceReport {
        val failures = linkedMapOf<String, String>()
        val competitorFailures = linkedMapOf<String, String>()
        val trends = mutableListOf<CreatorLiveTrend>()
        val uploads = mutableListOf<CreatorCompetitorUpload>()

        regions.map { it.trim().uppercase(Locale.ROOT) }.distinct().take(MAX_REGIONS).forEach { region ->
            checkActive()
            if (!region.matches(Regex("[A-Z]{2}"))) {
                failures[region] = "Invalid ISO country code."
            } else {
                try {
                    val url = "https://trends.google.com/trending/rss?geo=$region"
                    trends += parseGoogleTrends(fetchXml(url), region, url)
                } catch (error: Exception) {
                    failures[region] = error.message ?: "Google Trends RSS unavailable."
                }
            }
        }

        competitorChannelIds.map(String::trim).distinct().take(MAX_COMPETITORS).forEach { channelId ->
            checkActive()
            if (!channelId.matches(Regex("UC[A-Za-z0-9_-]{22}"))) {
                competitorFailures[channelId.take(48)] = "Use the channel's 24-character UC… channel ID."
            } else {
                try {
                    val url = "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"
                    uploads += parseYouTubeFeed(fetchXml(url), channelId)
                } catch (error: Exception) {
                    competitorFailures[channelId] = error.message ?: "YouTube channel RSS unavailable."
                }
            }
        }

        return CreatorLiveIntelligenceReport(
            trends.distinctBy { it.region + ":" + it.title.lowercase(Locale.ROOT) },
            uploads.distinctBy { it.videoId },
            failures,
            competitorFailures,
            System.currentTimeMillis()
        )
    }

    private fun fetchXml(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "DEADSHOT-AI/Phase2 (Android; RSS reader)")
        connection.setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml")
        try {
            val status = connection.responseCode
            check(status in 200..299) { "RSS server returned HTTP $status." }
            val stream = connection.inputStream
            val bytes = stream.use { readBounded(it, MAX_FEED_BYTES) }
            return String(bytes, Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { "RSS feed exceeded the safe download limit." }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun parseGoogleTrends(xml: String, region: String, sourceUrl: String): List<CreatorLiveTrend> {
        val parser = secureParser(xml)
        val result = mutableListOf<CreatorLiveTrend>()
        var insideItem = false
        var field = ""
        var title = ""
        var traffic = ""
        var published = ""
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    field = parser.name.orEmpty()
                    if (field == "item") {
                        insideItem = true
                        title = ""; traffic = ""; published = ""
                    }
                }
                XmlPullParser.TEXT -> if (insideItem) {
                    when (field) {
                        "title" -> title += parser.text.orEmpty()
                        "approx_traffic" -> traffic += parser.text.orEmpty()
                        "pubDate" -> published += parser.text.orEmpty()
                    }
                }
                XmlPullParser.END_TAG -> if (parser.name == "item" && insideItem) {
                    if (title.isNotBlank()) {
                        result += CreatorLiveTrend(title.trim(), region, traffic.trim(), parseDate(published.trim()), sourceUrl)
                    }
                    insideItem = false
                }
            }
        }
        return result.take(MAX_ITEMS_PER_FEED)
    }

    private fun parseYouTubeFeed(xml: String, channelId: String): List<CreatorCompetitorUpload> {
        val parser = secureParser(xml)
        val result = mutableListOf<CreatorCompetitorUpload>()
        var insideEntry = false
        var field = ""
        var title = ""
        var videoId = ""
        var published = ""
        var author = ""
        var videoUrl = ""
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    field = parser.name.orEmpty()
                    if (field == "entry") {
                        insideEntry = true
                        title = ""; videoId = ""; published = ""; author = ""; videoUrl = ""
                    } else if (insideEntry && field == "link" &&
                        (parser.getAttributeValue(null, "rel").orEmpty() == "alternate" ||
                            parser.getAttributeValue(null, "href").orEmpty().contains("watch?v="))
                    ) {
                        videoUrl = parser.getAttributeValue(null, "href").orEmpty()
                    }
                }
                XmlPullParser.TEXT -> if (insideEntry) {
                    when (field) {
                        "title" -> title += parser.text.orEmpty()
                        "videoId" -> videoId += parser.text.orEmpty()
                        "published" -> published += parser.text.orEmpty()
                        "name" -> author += parser.text.orEmpty()
                    }
                }
                XmlPullParser.END_TAG -> if (parser.name == "entry" && insideEntry) {
                    if (videoId.isNotBlank() && title.isNotBlank()) {
                        result += CreatorCompetitorUpload(
                            channelId, author.ifBlank { channelId }, title.trim(), videoId.trim(),
                            parseDate(published.trim()).takeIf { it != null },
                            videoUrl.ifBlank { "https://www.youtube.com/watch?v=$videoId" }
                        )
                    }
                    insideEntry = false
                }
            }
        }
        return result.take(MAX_ITEMS_PER_FEED)
    }

    private fun secureParser(xml: String): XmlPullParser {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        runCatching { parser.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { parser.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        parser.setInput(xml.reader())
        return parser
    }

    private fun parseDate(value: String): Long? {
        if (value.isBlank()) return null
        val formats = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )
        return formats.firstNotNullOfOrNull { format ->
            runCatching {
                SimpleDateFormat(format, Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(value)?.time
            }.getOrNull()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 12_000
        const val READ_TIMEOUT_MS = 18_000
        const val MAX_FEED_BYTES = 1_000_000
        const val MAX_ITEMS_PER_FEED = 15
        const val MAX_REGIONS = 6
        const val MAX_COMPETITORS = 12
    }
}
