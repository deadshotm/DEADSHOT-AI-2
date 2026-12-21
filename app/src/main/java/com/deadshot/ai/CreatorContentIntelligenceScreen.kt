package com.deadshot.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadshot.ai.core.research.CreatorLiveIntelligenceReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CreatorContentIntelligenceScreen(runtime: DeadshotRuntime, onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("deadshot_competitor_sources", android.content.Context.MODE_PRIVATE) }
    var channelIds by remember { mutableStateOf(preferences.getString("channel_ids", "").orEmpty()) }
    var loading by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<CreatorLiveIntelligenceReport?>(null) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize().background(Color(0xFF07090D)).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("LIVE CONTENT INTELLIGENCE", color = Color(0xFFE8EDF5), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Google Trends RSS + public YouTube channel feeds", color = Color(0xFF98A5B7), fontSize = 10.sp)
            }
            TextButton(onClick = onBack) { Text("BACK") }
        }
        Text(
            "Trend regions: US, GB, IN, AU and CA. To monitor competitors, paste their 24-character YouTube channel IDs (UC…). This free feed shows recent uploads, not private channel analytics or view counts.",
            color = Color(0xFF98A5B7), fontSize = 10.sp
        )
        OutlinedTextField(
            value = channelIds,
            onValueChange = { channelIds = it.take(1_200) },
            label = { Text("Competitor YouTube channel IDs, comma or line separated") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 4
        )
        Button(onClick = {
            if (!loading) {
                loading = true
                error = ""
                preferences.edit().putString("channel_ids", channelIds).apply()
                val ids = channelIds.split(',', '\n', ';', ' ', '\t').map { it.trim() }.filter { it.isNotBlank() }.distinct().take(12)
                scope.launch {
                    try {
                        report = withContext(Dispatchers.IO) {
                            runtime.liveIntelligence.fetchReport(
                                regions = listOf("US", "GB", "IN", "AU", "CA"),
                                competitorChannelIds = ids
                            )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        error = failure.message ?: "Live intelligence request failed."
                    } finally {
                        loading = false
                    }
                }
            }
        }, enabled = !loading, modifier = Modifier.fillMaxWidth()) {
            Text(if (loading) "FETCHING LIVE FEEDS…" else "FETCH LIVE TRENDS & COMPETITORS")
        }
        if (loading) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        if (error.isNotBlank()) IntelligencePanel("FETCH ERROR", error)
        report?.let { value ->
            Text("Fetched: " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(value.fetchedAtEpochMillis)), color = Color(0xFF98A5B7), fontSize = 9.sp)
            Text("TREND TOPIC CANDIDATES · heuristic score / 100", color = Color(0xFF58C8FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            if (value.trends.isEmpty()) {
                IntelligencePanel("NO TREND DATA", "Google Trends RSS returned no trend rows. Check the connection or try again later.")
            }
            value.topicCandidates().take(25).forEach { candidate ->
                IntelligencePanel(
                    "${candidate.score}/100 · ${candidate.title}",
                    "Regions: ${candidate.regions.joinToString()} · Approximate traffic: ${candidate.traffic.ifBlank { "not supplied" }}"
                )
            }
            Text("COMPETITOR RECENT UPLOADS", color = Color(0xFF58C8FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            if (value.competitorUploads.isEmpty()) {
                IntelligencePanel("NO COMPETITOR UPLOADS", "Add valid channel IDs above. The feed reports recent public uploads only.")
            }
            value.competitorUploads.sortedByDescending { it.publishedAtEpochMillis ?: 0L }.take(30).forEach { item ->
                IntelligencePanel(
                    item.channelName,
                    item.title + "\n" + item.videoUrl
                )
            }
            if (value.regionFailures.isNotEmpty()) {
                IntelligencePanel("TREND FEED ERRORS", value.regionFailures.entries.joinToString("\n") { it.key + ": " + it.value })
            }
            if (value.competitorFailures.isNotEmpty()) {
                IntelligencePanel("COMPETITOR FEED ERRORS", value.competitorFailures.entries.joinToString("\n") { it.key + ": " + it.value })
            }
        }
        IntelligencePanel(
            "SCORING TRANSPARENCY",
            "Candidate score combines an approximate traffic bucket, feed freshness and presence across regions. It is a prioritisation heuristic, not a search-volume forecast, view-count estimate or guarantee of video performance."
        )
    }
}

@Composable
private fun IntelligencePanel(title: String, body: String) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF141A24))) {
        Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = Color(0xFFE8EDF5), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(body, color = Color(0xFF98A5B7), fontSize = 10.sp, lineHeight = 14.sp)
        }
    }
}
