package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.HistoryBundle
import com.example.data.formatByteSize
import com.example.ui.components.EmptyStateView
import com.example.ui.components.SectionCard
import com.example.ui.components.StatusPill
import com.example.ui.components.extractionStatusColors
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoFontFamily

@Composable
fun HistoryScreen(
    bundle: HistoryBundle
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalSemanticColors.current
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf(
        "Jobs (${bundle.jobs.size})",
        "Exports (${bundle.exports.size})",
        "Logs (${bundle.logs.size})"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("history_screen")
    ) {
        TabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(title, maxLines = 1) }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (selectedTab) {
                0 -> {
                    if (bundle.jobs.isEmpty()) {
                        item {
                            EmptyStateView(
                                icon = Icons.Filled.History,
                                title = "No processing jobs yet",
                                message = "Completed and active bulk URL extraction jobs are saved here permanently in SQLite."
                            )
                        }
                    } else {
                        items(bundle.jobs, key = { it.id }) { job ->
                            val (fg, bg) = extractionStatusColors(job.status)
                            SectionCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("#${job.id} • ${job.jobName}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    StatusPill(job.status, fg, bg)
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "URLs: ${job.processedUrls}/${job.totalUrls} • OK: ${job.successfulUrls} • Partial: ${job.partialUrls} • Restricted: ${job.restrictedUrls} • Failed: ${job.failedUrls}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                                Text(
                                    "Businesses: ${job.businessesFound} • Emails: ${job.emailsFound} • Phones: ${job.phonesFound}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                    color = cs.primary
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Started: ${job.createdAt.replace('T', ' ').trimEnd('Z')}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                1 -> {
                    if (bundle.exports.isEmpty()) {
                        item {
                            EmptyStateView(
                                icon = Icons.Filled.DownloadDone,
                                title = "No exports recorded yet",
                                message = "Exported XLSX, CSV, TXT, and JSON files appear here with record count and size."
                            )
                        }
                    } else {
                        items(bundle.exports, key = { it.id }) { exp ->
                            SectionCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(exp.filename, style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    StatusPill(exp.format, sem.success, sem.successContainer)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${exp.recordCount} records • ${exp.columnCount} cols • ${formatByteSize(exp.fileSizeBytes)} • Scope: ${exp.scope}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                                Text(
                                    exp.createdAt.replace('T', ' ').trimEnd('Z'),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                else -> {
                    if (bundle.logs.isEmpty()) {
                        item {
                            EmptyStateView(
                                icon = Icons.Filled.Terminal,
                                title = "No extraction logs",
                                message = "Detailed engine activity and error diagnostics will appear here."
                            )
                        }
                    } else {
                        items(bundle.logs, key = { it.id }) { log ->
                            val (fg, bg) = extractionStatusColors(log.level)
                            SectionCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    StatusPill(log.level, fg, bg)
                                    Text(log.createdAt.replace('T', ' ').trimEnd('Z'), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                                }
                                if (log.url.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(log.url, style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily), color = cs.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(log.message, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
