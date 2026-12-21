package com.deadshot.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun CreatorYouTubeAnalyticsScreen(
    runtime: DeadshotRuntime,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val endDate = remember { LocalDate.now() }
    val startDate = remember { endDate.minusDays(28) }
    var loading by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf<com.deadshot.ai.core.workflow.CreatorYouTubeAnalyticsSnapshot?>(null) }
    var error by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF07090D)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("YOUTUBE ANALYTICS", color = Color(0xFFE8EDF5), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("The Cosmic Lens · last 28 days", color = Color(0xFF98A5B7), fontSize = 10.sp)
            }
            TextButton(onClick = onBack) { Text("BACK") }
        }
        Text(
            "Live data is read from the connected YouTube Analytics API. No sample or estimated channel metrics are displayed.",
            color = Color(0xFF98A5B7),
            fontSize = 11.sp
        )
        Button(
            onClick = {
                if (!loading) {
                    loading = true
                    error = ""
                    scope.launch {
                        try {
                            snapshot = runtime.youtubeApiClient.analytics(startDate.toString(), endDate.toString())
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure.message ?: "YouTube Analytics request failed."
                        } finally {
                            loading = false
                        }
                    }
                }
            },
            enabled = !loading,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (loading) "FETCHING LIVE ANALYTICS…" else "FETCH LIVE ANALYTICS") }

        if (loading) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        if (error.isNotBlank()) {
            AnalyticsPanel("ANALYTICS UNAVAILABLE", error, warning = true)
        }
        snapshot?.let { data ->
            Text("Period: $startDate to $endDate", color = Color(0xFF98A5B7), fontSize = 10.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnalyticsMetric("VIEWS", data.views.toString(), Modifier.weight(1f))
                AnalyticsMetric("WATCH TIME", String.format(Locale.US, "%.1f h", data.estimatedMinutesWatched / 60.0), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnalyticsMetric("AVG VIEW DURATION", "${data.averageViewDurationSeconds.toLong()} sec", Modifier.weight(1f))
                AnalyticsMetric("AVG VIEWED", String.format(Locale.US, "%.1f%%", data.averageViewPercentage), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnalyticsMetric("SUBSCRIBERS GAINED", data.subscribersGained.toString(), Modifier.weight(1f))
                AnalyticsMetric("SUBSCRIBERS LOST", data.subscribersLost.toString(), Modifier.weight(1f))
            }
            Text(
                "Fetched: " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(java.util.Date(data.fetchedAtEpochMillis)),
                color = Color(0xFF98A5B7),
                fontSize = 9.sp
            )
        }
    }
}

@Composable
private fun AnalyticsMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF141A24))
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, color = Color(0xFF98A5B7), fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text(value, color = Color(0xFFE8EDF5), fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun AnalyticsPanel(title: String, body: String, warning: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF141A24))
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = if (warning) Color(0xFFFFC66D) else Color(0xFF438EFF), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(body, color = Color(0xFFE8EDF5), fontSize = 11.sp)
        }
    }
}
