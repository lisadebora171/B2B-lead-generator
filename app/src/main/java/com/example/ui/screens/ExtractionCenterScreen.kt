package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ExtractionStatusBundle
import com.example.ui.components.EmptyStateView
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.extractionStatusColors
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExtractionCenterScreen(
    bundle: ExtractionStatusBundle,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onRetryFailed: () -> Unit,
    onClearQueue: () -> Unit,
    onRefresh: () -> Unit,
    onOpenCollector: () -> Unit,
    onOpenResults: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalSemanticColors.current
    val job = bundle.job

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("extraction_center_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Extraction Center",
                subtitle = "Persistent WorkManager queue • Safe background execution",
                trailing = {
                    OutlinedButton(onClick = onRefresh) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh status", modifier = Modifier.size(16.dp))
                    }
                }
            )
        }

        if (!bundle.hasJob || job == null) {
            item {
                SectionCard {
                    EmptyStateView(
                        icon = Icons.Filled.Sync,
                        title = "No active extraction job",
                        message = "Submit URLs in the Bulk URL Collector to launch a concurrent native Kotlin extraction job.",
                        actionLabel = "Go to Bulk Collector",
                        onAction = onOpenCollector
                    )
                }
            }
            return@LazyColumn
        }

        // Progress & Controls Card
        item {
            val animProgress by animateFloatAsState(targetValue = job.progressFraction, label = "jobProgress")
            val pct = (job.progressFraction * 100).toInt()
            val (fg, bg) = extractionStatusColors(bundle.queueState.ifBlank { job.status })
            val isRunning = bundle.queueState == "RUNNING"
            val isPaused = bundle.queueState == "PAUSED"

            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "#${job.id} • ${job.jobName}",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Concurrency: ${job.concurrency} worker(s) • Created ${job.createdAt.take(16).replace('T', ' ')}",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    StatusPill(text = bundle.queueState.ifBlank { job.status }, color = fg, backgroundColor = bg)
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${job.processedUrls} of ${job.totalUrls} URLs processed",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = "$pct%",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = fg
                    )
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { animProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = fg,
                    trackColor = cs.surfaceContainerHighest
                )

                Spacer(Modifier.height(14.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isRunning) {
                        Button(
                            onClick = onPause,
                            modifier = Modifier.testTag("pause_extraction_btn"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = sem.warning,
                                contentColor = cs.surface
                            )
                        ) {
                            Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Pause")
                        }
                    } else if (job.pendingUrls > 0) {
                        Button(
                            onClick = onResume,
                            modifier = Modifier.testTag("resume_extraction_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = sem.success)
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isPaused) "Resume" else "Start")
                        }
                    }

                    if (isRunning || isPaused) {
                        OutlinedButton(
                            onClick = onStop,
                            modifier = Modifier.testTag("stop_extraction_btn")
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = null, tint = cs.error, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Stop", color = cs.error)
                        }
                    }

                    FilledTonalButton(
                        onClick = onRetryFailed,
                        enabled = job.failedUrls > 0,
                        modifier = Modifier.testTag("retry_failed_btn")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Retry Failed (${job.failedUrls})")
                    }

                    OutlinedButton(
                        onClick = onClearQueue,
                        enabled = job.pendingUrls > 0,
                        modifier = Modifier.testTag("clear_queue_btn")
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear Queue")
                    }

                    FilledTonalButton(onClick = onOpenResults) {
                        Icon(Icons.Filled.Business, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("View Results")
                    }
                }
            }
        }

        // All 8 Live Statistics Tiles
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile("Total URLs", job.totalUrls.toString(), Icons.Filled.Link, cs.primary, cs.primaryContainer, Modifier.weight(1f))
                    MetricTile("Processed", job.processedUrls.toString(), Icons.Filled.Sync, sem.info, sem.infoContainer, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile("Successful", job.successfulUrls.toString(), Icons.Filled.CheckCircle, sem.success, sem.successContainer, Modifier.weight(1f), subtitle = "${job.partialUrls} partial")
                    MetricTile("Failed", job.failedUrls.toString(), Icons.Filled.Error, cs.error, cs.errorContainer, Modifier.weight(1f), subtitle = "${job.restrictedUrls} restricted")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile("Pending", job.pendingUrls.toString(), Icons.Filled.HourglassTop, sem.warning, sem.warningContainer, Modifier.weight(1f))
                    MetricTile("Businesses", job.businessesFound.toString(), Icons.Filled.Business, cs.primary, cs.primaryContainer, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile("Emails Found", job.emailsFound.toString(), Icons.Filled.Email, sem.success, sem.successContainer, Modifier.weight(1f))
                    MetricTile("Phones Found", job.phonesFound.toString(), Icons.Filled.Phone, cs.tertiary, cs.tertiaryContainer, Modifier.weight(1f))
                }
            }
        }

        // Live Extraction Log Stream
        item {
            SectionHeader(
                title = "Live Extraction Logs (${bundle.logs.size})",
                subtitle = "Distinguishes restricted sources cleanly from network failures"
            )
        }
        items(bundle.logs, key = { it.id }) { log ->
            val (fg, bg) = extractionStatusColors(log.level)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = cs.surfaceContainer,
                border = BorderStroke(0.8.dp, sem.cardBorder)
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(log.level, fg, bg)
                        Text(
                            text = log.createdAt.takeLast(9).trimEnd('Z'),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    if (log.url.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = log.url,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = log.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurface
                    )
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}
