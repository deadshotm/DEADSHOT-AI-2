package com.deadshot.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadshot.ai.core.media.CreatorClaimReviewStatus
import com.deadshot.ai.core.media.CreatorResearchEvidence
import com.deadshot.ai.core.media.CreatorResearchEvidenceLedger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class CreatorEvidenceReviewItem(
    val projectId: String,
    val projectDirectory: File,
    val evidence: CreatorResearchEvidence
)

@Composable
fun CreatorResearchEvidenceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val projectsRoot = remember(context) { File(context.filesDir, "creator-projects").canonicalFile }
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<CreatorEvidenceReviewItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }

    suspend fun loadItems(): List<CreatorEvidenceReviewItem> = withContext(Dispatchers.IO) {
        if (!projectsRoot.isDirectory) return@withContext emptyList()
        projectsRoot.listFiles().orEmpty()
            .filter { it.isDirectory }
            .mapNotNull { directory ->
                val safeDirectory = runCatching { directory.canonicalFile }.getOrNull() ?: return@mapNotNull null
                if (!safeDirectory.toPath().startsWith(projectsRoot.toPath())) return@mapNotNull null
                val ledger = CreatorResearchEvidenceLedger(safeDirectory)
                safeDirectory.name to ledger.listRecords().map { evidence ->
                    CreatorEvidenceReviewItem(safeDirectory.name, safeDirectory, evidence)
                }
            }
            .flatMap { it.second }
            .sortedWith(compareBy<CreatorEvidenceReviewItem> { it.projectId }.thenBy { it.evidence.claimId })
    }

    suspend fun refresh() {
        loading = true
        items = loadItems()
        loading = false
    }

    LaunchedEffect(projectsRoot) { refresh() }

    fun review(item: CreatorEvidenceReviewItem, status: CreatorClaimReviewStatus) {
        scope.launch {
            loading = true
            message = ""
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    CreatorResearchEvidenceLedger(item.projectDirectory).review(
                        claimId = item.evidence.claimId,
                        status = status,
                        reviewer = "local-owner-review",
                        reviewedAtEpochMillis = System.currentTimeMillis()
                    )
                }
            }
            message = result.fold(
                onSuccess = { "${item.evidence.claimId}: ${status.name}" },
                onFailure = { "Review failed: ${it.message ?: "unknown error"}" }
            )
            items = loadItems()
            loading = false
        }
    }

    Column(
        Modifier.fillMaxSize()
            .background(Color(0xFF07090D))
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("RESEARCH EVIDENCE", color = Color(0xFFE1E5EC), fontSize = 18.sp)
                Text("Review source excerpts before claims can unlock final export.", color = Color(0xFF929CAB), fontSize = 10.sp)
            }
            OutlinedButton(onClick = onBack) { Text("BACK") }
        }

        if (message.isNotBlank()) Text(message, color = Color(0xFF76D6FF), fontSize = 11.sp)
        if (loading) {
            CircularProgressIndicator(color = Color(0xFF55DFFF))
        } else if (items.isEmpty()) {
            Text(
                "No saved research evidence records were found. Research claims are not automatically trusted; source evidence must be saved and reviewed first.",
                color = Color(0xFFB8C2D2),
                fontSize = 12.sp
            )
        } else {
            Text("${items.size} evidence record(s)", color = Color(0xFF929CAB), fontSize = 10.sp)
            items.forEach { item ->
                val evidence = item.evidence
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF141A24))
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(13.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text("${item.projectId} · ${evidence.claimId}", color = Color(0xFF76D6FF), fontSize = 10.sp)
                        Text(evidence.claimText, color = Color(0xFFE8EDF5), fontSize = 13.sp)
                        Text("SOURCE · ${evidence.sourceTitle}", color = Color(0xFFC7D0DE), fontSize = 10.sp)
                        Text(evidence.sourceUrl, color = Color(0xFF8CB8F0), fontSize = 9.sp)
                        Text("SUPPORTING EXCERPT", color = Color(0xFF929CAB), fontSize = 9.sp)
                        Text(evidence.supportingExcerpt, color = Color(0xFFCBD3DF), fontSize = 11.sp)
                        Text("STATUS · ${evidence.status.name}", color = Color(0xFFFFC66D), fontSize = 10.sp)
                        if (evidence.status == CreatorClaimReviewStatus.PENDING ||
                            evidence.status == CreatorClaimReviewStatus.NEEDS_MORE_SOURCES
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { review(item, CreatorClaimReviewStatus.VERIFIED) },
                                    modifier = Modifier.weight(1f)
                                ) { Text("VERIFY") }
                                OutlinedButton(
                                    onClick = { review(item, CreatorClaimReviewStatus.REJECTED) },
                                    modifier = Modifier.weight(1f)
                                ) { Text("REJECT") }
                            }
                            OutlinedButton(
                                onClick = { review(item, CreatorClaimReviewStatus.NEEDS_MORE_SOURCES) },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("NEED MORE SOURCES") }
                        } else {
                            Text(
                                "Reviewed by ${evidence.reviewedBy ?: "unknown"}",
                                color = Color(0xFF929CAB),
                                fontSize = 9.sp
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
