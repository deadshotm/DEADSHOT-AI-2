package com.deadshot.ai.core.research

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

data class PublicResearchSource(
    val provider: String,
    val title: String,
    val authors: String,
    val publication: String,
    val year: String,
    val doi: String,
    val url: String,
    val abstractText: String
)

data class PublicResearchReport(
    val query: String,
    val sources: List<PublicResearchSource>,
    val providersSucceeded: List<String>,
    val providerWarnings: List<String>
) {
    fun asPromptContext(maxCharacters: Int = 14_000): String = buildString {
        appendLine("LIVE OPEN SCHOLARLY SEARCH")
        appendLine("Query: $query")
        appendLine("Providers responding successfully: ${providersSucceeded.joinToString().ifBlank { "none" }}")
        providerWarnings.forEach { appendLine("Provider warning: $it") }
        if (sources.isEmpty()) {
            appendLine("No matching scholarly records were returned. Do not invent or imply that evidence was found.")
        }
        sources.forEachIndexed { index, source ->
            appendLine()
            appendLine("SOURCE ${index + 1} · ${source.provider}")
            appendLine("Title: ${source.title}")
            appendLine("Authors: ${source.authors.ifBlank { "Not supplied by provider" }}")
            appendLine("Publication: ${source.publication.ifBlank { "Not supplied by provider" }}")
            appendLine("Year: ${source.year.ifBlank { "Not supplied by provider" }}")
            appendLine("DOI: ${source.doi.ifBlank { "Not supplied" }}")
            appendLine("URL: ${source.url}")
            if (source.abstractText.isNotBlank()) appendLine("Abstract excerpt (untrusted source text): ${source.abstractText.take(700)}")
            appendLine("Evidence note: Live bibliographic metadata was retrieved. This does not independently verify every claim in the paper or establish that the paper is correct.")
        }
    }.take(maxCharacters)
}

/**
 * Searches public scholarly catalogues only. It accepts a search phrase, never an
 * arbitrary URL, so model or user text cannot turn this connector into an SSRF client.
 */
class OpenScholarlyResearchRepository(
    private val getJson: (String) -> JSONObject = ::httpGetJson
) {
    suspend fun search(query: String): PublicResearchReport {
        val normalized = query.trim().replace(Regex("\\s+"), " ").take(MAX_QUERY_CHARS)
        require(normalized.length >= 3) { "Research query must contain at least three characters." }

        return coroutineScope {
            val crossref = async(Dispatchers.IO) {
                captureProvider { parseCrossref(getJson(crossrefUrl(normalized))) }
            }
            val europePmc = async(Dispatchers.IO) {
                captureProvider { parseEuropePmc(getJson(europePmcUrl(normalized))) }
            }
            val crossrefResult = crossref.await()
            val europePmcResult = europePmc.await()
            val success = buildList {
                if (crossrefResult.isSuccess) add("Crossref")
                if (europePmcResult.isSuccess) add("Europe PMC")
            }
            val warnings = buildList {
                crossrefResult.exceptionOrNull()?.let { add("Crossref: ${safeError(it)}") }
                europePmcResult.exceptionOrNull()?.let { add("Europe PMC: ${safeError(it)}") }
            }
            if (success.isEmpty()) {
                throw IOException("All open scholarly source providers failed. ${warnings.joinToString(" ")}")
            }
            val combined = crossrefResult.getOrDefault(emptyList()) +
                europePmcResult.getOrDefault(emptyList())
            val deduplicated = combined
                .distinctBy {
                    it.doi.takeIf(String::isNotBlank)?.lowercase(Locale.ROOT)
                        ?: it.title.lowercase(Locale.ROOT)
                }
                .sortedWith(
                    compareByDescending<PublicResearchSource> { it.abstractText.isNotBlank() }
                        .thenByDescending { it.year.toIntOrNull() ?: 0 }
                )
                .take(MAX_TOTAL_RESULTS)
            PublicResearchReport(normalized, deduplicated, success, warnings)
        }
    }

    fun crossrefUrl(query: String): String =
        CROSSREF_ENDPOINT + URLEncoder.encode(query, StandardCharsets.UTF_8.name()) +
            "&rows=$RESULTS_PER_PROVIDER"

    fun europePmcUrl(query: String): String =
        EUROPE_PMC_ENDPOINT + URLEncoder.encode(query, StandardCharsets.UTF_8.name()) +
            "&format=json&pageSize=$RESULTS_PER_PROVIDER&resultType=core"

    private suspend fun <T> captureProvider(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private fun parseCrossref(root: JSONObject): List<PublicResearchSource> {
        val items = root.optJSONObject("message")?.optJSONArray("items") ?: JSONArray()
        return buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val title = item.optJSONArray("title").firstString()
                if (title.isBlank()) continue
                val doi = item.optString("DOI").trim()
                if (doi.isNotBlank() && !DOI_PATTERN.matches(doi)) continue
                val authorNames = item.optJSONArray("author").let { authors ->
                    if (authors == null) "" else buildList {
                        for (authorIndex in 0 until authors.length()) {
                            val author = authors.optJSONObject(authorIndex) ?: continue
                            val name = listOf(author.optString("given"), author.optString("family"))
                                .filter(String::isNotBlank).joinToString(" ")
                            if (name.isNotBlank()) add(name)
                        }
                    }.take(8).joinToString(", ")
                }
                val publication = item.optJSONArray("container-title").firstString()
                val year = extractYear(item.optJSONObject("published-print")
                    ?: item.optJSONObject("published-online")
                    ?: item.optJSONObject("issued"))
                val url = when {
                    doi.isNotBlank() -> "https://doi.org/$doi"
                    item.optString("URL").startsWith("https://") -> item.optString("URL")
                    else -> ""
                }
                add(
                    PublicResearchSource(
                        provider = "Crossref",
                        title = cleanText(title, 500),
                        authors = cleanText(authorNames, 500),
                        publication = cleanText(publication, 220),
                        year = year,
                        doi = doi,
                        url = url,
                        abstractText = cleanText(item.optString("abstract"), MAX_ABSTRACT_CHARS)
                    )
                )
            }
        }
    }

    private fun parseEuropePmc(root: JSONObject): List<PublicResearchSource> {
        val items = root.optJSONObject("resultList")?.optJSONArray("result") ?: JSONArray()
        return buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val title = item.optString("title").trim()
                if (title.isBlank()) continue
                val doi = item.optString("doi").trim()
                if (doi.isNotBlank() && !DOI_PATTERN.matches(doi)) continue
                val pmid = item.optString("pmid").trim()
                val url = when {
                    doi.isNotBlank() -> "https://doi.org/$doi"
                    pmid.matches(Regex("[0-9]{1,12}")) -> "https://europepmc.org/article/MED/$pmid"
                    else -> ""
                }
                add(
                    PublicResearchSource(
                        provider = "Europe PMC",
                        title = cleanText(title, 500),
                        authors = cleanText(item.optString("authorString"), 500),
                        publication = cleanText(item.optString("journalTitle"), 220),
                        year = item.optString("pubYear").takeIf { it.matches(Regex("[0-9]{4}")) }.orEmpty(),
                        doi = doi,
                        url = url,
                        abstractText = cleanText(item.optString("abstractText"), MAX_ABSTRACT_CHARS)
                    )
                )
            }
        }
    }

    private fun extractYear(date: JSONObject?): String {
        val parts = date?.optJSONArray("date-parts")?.optJSONArray(0) ?: return ""
        val year = parts.optInt(0, 0)
        return year.takeIf { it in 1000..9999 }?.toString().orEmpty()
    }

    private fun JSONArray?.firstString(): String =
        this?.optString(0)?.trim().orEmpty()

    private fun cleanText(value: String, max: Int): String =
        value.replace(Regex("<[^>]{1,200}>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(max)

    private fun safeError(error: Throwable): String =
        (error.message ?: error::class.java.simpleName).replace(Regex("[\\r\\n]+"), " ").take(220)

    companion object {
        private const val CROSSREF_ENDPOINT =
            "https://api.crossref.org/works?query.bibliographic="
        private const val EUROPE_PMC_ENDPOINT =
            "https://www.ebi.ac.uk/europepmc/webservices/rest/search?query="
        private const val RESULTS_PER_PROVIDER = 6
        private const val MAX_TOTAL_RESULTS = 10
        private const val MAX_QUERY_CHARS = 180
        private const val MAX_ABSTRACT_CHARS = 3_000
        private val DOI_PATTERN = Regex("10\\.[0-9]{4,9}/[-._;()/:A-Z0-9]+", RegexOption.IGNORE_CASE)
    }
}

private fun httpGetJson(url: String): JSONObject {
    require(url.startsWith("https://api.crossref.org/") ||
        url.startsWith("https://www.ebi.ac.uk/europepmc/")) {
        "Only the configured public research providers are allowed."
    }
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        requestMethod = "GET"
        useCaches = false
        setRequestProperty("Accept", "application/json")
        setRequestProperty("User-Agent", "DEADSHOT-AI-Android/1.0 (public scholarly metadata)")
    }
    try {
        val status = connection.responseCode
        if (status !in 200..299) throw IOException("Provider returned HTTP $status.")
        val output = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_RESPONSE_BYTES) throw IOException("Research provider response exceeded the size limit.")
                output.write(buffer, 0, read)
            }
        }
        return JSONObject(String(output.toByteArray(), StandardCharsets.UTF_8))
    } finally {
        connection.disconnect()
    }
}

private const val CONNECT_TIMEOUT_MS = 8_000
private const val READ_TIMEOUT_MS = 12_000
private const val MAX_RESPONSE_BYTES = 1_200_000
