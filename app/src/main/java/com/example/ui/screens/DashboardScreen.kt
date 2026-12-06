package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppDestination
import com.example.data.DashboardSummary
import com.example.data.formatByteSize
import com.example.ui.components.EmptyStateView
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.extractionStatusColors
import com.example.ui.components.sourceTypeColors
import com.example.ui.components.sourceTypeLabel
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoFontFamily

@Composable
fun DashboardScreen(
    summary: DashboardSummary,
    queueState: String,
    onNavigate: (AppDestination) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalSemanticColors.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("dashboard_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Hero Banner Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0xFF283A5A))
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Image(
                        painter = painterResource(id = R.drawable.img_dashboard_hero_1796540145669),
                        contentDescription = "B2B Data Collector Pro banner",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        Color(0xE6090E1A),
                                        Color(0xB30F172A),
                                        Color(0x590F172A)
                                    )
                                )
                            )
                    )
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = Color(0xFF064E3B).copy(alpha = 0.85f),
                                border = BorderStroke(0.5.dp, Color(0xFF34D399))
                            ) {
                                Text(
                                    text = "100% NATIVE KOTLIN",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF6EE7B7),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = Color(0xFF172B4D).copy(alpha = 0.85f),
                                border = BorderStroke(0.5.dp, Color(0xFF60A5FA))
                            ) {
                                Text(
                                    text = "ZERO-CONFIG",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFBFDBFE),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "B2B Data Collector Pro",
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Standalone on-device Kotlin engine (OkHttp + Jsoup + Room SQLite). Process up to 500 public URLs per job with zero API keys or servers.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFCBD5E1)
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { onNavigate(AppDestination.COLLECTOR) },
                                modifier = Modifier.testTag("dashboard_start_btn"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF2563EB),
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Filled.AddLink, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Bulk Collect")
                            }
                            if (queueState == "RUNNING" || summary.pendingUrls > 0) {
                                Button(
                                    onClick = { onNavigate(AppDestination.EXTRACTION) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF059669),
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Filled.PlayCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Live Queue (${summary.pendingUrls})")
                                }
                            } else {
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onNavigate(AppDestination.EXPORT) },
                                    color = Color.White.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Filled.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Export", style = MaterialTheme.typography.labelLarge, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // All 8 Live Database KPIs (4 rows x 2)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        label = "Total Businesses",
                        value = summary.totalBusinesses.toString(),
                        icon = Icons.Filled.Business,
                        accentColor = cs.primary,
                        accentBg = cs.primaryContainer,
                        subtitle = "${summary.avgQualityScore}% avg",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "URLs Submitted",
                        value = summary.totalUrlsSubmitted.toString(),
                        icon = Icons.Filled.Link,
                        accentColor = sem.info,
                        accentBg = sem.infoContainer,
                        subtitle = "${summary.totalJobs} jobs",
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        label = "Successfully Processed",
                        value = summary.successfulUrls.toString(),
                        icon = Icons.Filled.CheckCircle,
                        accentColor = sem.success,
                        accentBg = sem.successContainer,
                        subtitle = if (summary.partialBusinesses > 0) "${summary.partialBusinesses} partial" else null,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Failed URLs",
                        value = summary.failedUrls.toString(),
                        icon = Icons.Filled.ErrorOutline,
                        accentColor = cs.error,
                        accentBg = cs.errorContainer,
                        subtitle = if (summary.restrictedSources > 0) "${summary.restrictedSources} restricted" else null,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        label = "Business Emails",
                        value = summary.totalEmails.toString(),
                        icon = Icons.Filled.Email,
                        accentColor = sem.success,
                        accentBg = sem.successContainer,
                        subtitle = "${summary.mxAvailableEmails} MX",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Phone Numbers",
                        value = summary.totalPhones.toString(),
                        icon = Icons.Filled.Phone,
                        accentColor = cs.tertiary,
                        accentBg = cs.tertiaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        label = "Duplicate Records",
                        value = summary.duplicateRecords.toString(),
                        icon = Icons.Filled.ContentCopy,
                        accentColor = sem.warning,
                        accentBg = sem.warningContainer,
                        subtitle = if (summary.duplicateRecords > 0) "cleanable" else "clean",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Pending URLs",
                        value = summary.pendingUrls.toString(),
                        icon = Icons.Filled.HourglassTop,
                        accentColor = cs.primary,
                        accentBg = cs.primaryContainer,
                        subtitle = formatByteSize(summary.dbSizeBytes),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Quick Tools Carousel
        item {
            SectionHeader(title = "Quick Actions", subtitle = "Jump directly to any local workflow")
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    QuickToolChip("Email MX Check", Icons.Filled.MarkEmailRead, sem.success, sem.successContainer) {
                        onNavigate(AppDestination.EMAIL_VALIDATION)
                    }
                }
                item {
                    QuickToolChip("Data Cleaning", Icons.Filled.AutoFixHigh, cs.tertiary, cs.tertiaryContainer) {
                        onNavigate(AppDestination.DATA_CLEANING)
                    }
                }
                item {
                    QuickToolChip("Spreadsheet Table", Icons.Filled.Business, cs.primary, cs.primaryContainer) {
                        onNavigate(AppDestination.BUSINESSES)
                    }
                }
                item {
                    QuickToolChip("Export XLSX/CSV", Icons.Filled.Download, sem.warning, sem.warningContainer) {
                        onNavigate(AppDestination.EXPORT)
                    }
                }
                item {
                    QuickToolChip("SQLite Backup", Icons.Filled.Storage, sem.info, sem.infoContainer) {
                        onNavigate(AppDestination.SETTINGS)
                    }
                }
            }
        }

        // Processing / Source Overview
        item {
            SectionCard {
                SectionHeader(
                    title = "Processing Overview",
                    subtitle = "${summary.totalJobs} job(s) • ${summary.totalExports} export(s) • Room DB ${formatByteSize(summary.dbSizeBytes)}"
                )
                Spacer(Modifier.height(12.dp))
                if (summary.bySource.isEmpty()) {
                    Text(
                        text = "No extracted records yet. Paste public business URLs in Bulk Collector to begin.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                } else {
                    val maxVal = (summary.bySource.values.maxOrNull() ?: 1).coerceAtLeast(1)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        summary.bySource.entries.sortedByDescending { it.value }.forEach { (src, cnt) ->
                            val (fg, _) = sourceTypeColors(src)
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(sourceTypeLabel(src), style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        cnt.toString(),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                        color = fg
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                LinearProgressIndicator(
                                    progress = { (cnt.toFloat() / maxVal.toFloat()).coerceIn(0.05f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(7.dp)
                                        .clip(RoundedCornerShape(999.dp)),
                                    color = fg,
                                    trackColor = cs.surfaceContainerHighest
                                )
                            }
                        }
                    }
                }
            }
        }

        // Recent Collection Jobs
        item {
            SectionHeader(
                title = "Recent Collection Jobs",
                trailing = {
                    TextButton(onClick = { onNavigate(AppDestination.HISTORY) }) {
                        Text("View all")
                    }
                }
            )
        }
        if (summary.recentJobs.isEmpty()) {
            item {
                SectionCard {
                    EmptyStateView(
                        icon = Icons.Filled.AddLink,
                        title = "Ready for your first collection job",
                        message = "Paste up to 500 business websites, contact pages, directories, Facebook, LinkedIn, or Google Maps links — no API keys needed.",
                        actionLabel = "Open Bulk Collector",
                        onAction = { onNavigate(AppDestination.COLLECTOR) }
                    )
                }
            }
        } else {
            items(summary.recentJobs, key = { "job-${it.id}" }) { job ->
                val (fg, bg) = extractionStatusColors(job.status)
                SectionCard(
                    modifier = Modifier.clickable { onNavigate(AppDestination.EXTRACTION) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = job.jobName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${job.processedUrls}/${job.totalUrls} URLs • ${job.emailsFound} emails • ${job.phonesFound} phones",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(text = job.status, color = fg, backgroundColor = bg)
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { job.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = fg,
                        trackColor = cs.surfaceContainerHighest
                    )
                }
            }
        }

        // Latest Collected Businesses
        if (summary.latestBusinesses.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Latest Collected Businesses",
                    trailing = {
                        TextButton(onClick = { onNavigate(AppDestination.BUSINESSES) }) {
                            Text("Open table")
                        }
                    }
                )
            }
            items(summary.latestBusinesses, key = { "biz-${it.id}" }) { rec ->
                val (fg, bg) = extractionStatusColors(rec.extractionStatus)
                SectionCard(
                    modifier = Modifier.clickable { onNavigate(AppDestination.BUSINESSES) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rec.businessName.ifBlank { rec.sourceUrl },
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val detail = buildList {
                                if (rec.businessEmail.isNotBlank()) add(rec.businessEmail)
                                if (rec.phoneNumber.isNotBlank()) add(rec.phoneNumber)
                                if (isEmpty()) add(sourceTypeLabel(rec.sourceType))
                            }.joinToString(" • ")
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(
                            text = if (rec.extractionStatus == "RESTRICTED_OR_UNAVAILABLE") "RESTRICTED" else rec.extractionStatus,
                            color = fg,
                            backgroundColor = bg
                        )
                    }
                }
            }
        }

        // Recent Export History
        if (summary.recentExports.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Recent Export History",
                    trailing = {
                        TextButton(onClick = { onNavigate(AppDestination.EXPORT) }) {
                            Text("Export Center")
                        }
                    }
                )
            }
            items(summary.recentExports, key = { "exp-${it.id}" }) { exp ->
                SectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = exp.filename,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${exp.recordCount} records • ${exp.columnCount} cols • ${formatByteSize(exp.fileSizeBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(text = exp.format, color = cs.primary, backgroundColor = cs.primaryContainer)
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun QuickToolChip(
    label: String,
    icon: ImageVector,
    tint: Color,
    bg: Color,
    onClick: () -> Unit
) {
    val sem = LocalSemanticColors.current
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, sem.cardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(bg),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}
