package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.CleaningReport
import com.example.ui.components.SectionCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoFontFamily

@Composable
fun DataCleaningScreen(
    report: CleaningReport,
    isCleaning: Boolean,
    onNormalizeAll: () -> Unit,
    onRemoveDuplicates: () -> Unit,
    onRefreshAudit: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalSemanticColors.current
    val s = report.summary

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("data_cleaning_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Data Cleaning Engine",
                subtitle = "Normalization • Quality scoring • Strict duplicate detection",
                trailing = {
                    OutlinedButton(onClick = onRefreshAudit, enabled = !isCleaning) {
                        Text("Re-scan")
                    }
                }
            )
        }

        // Strict Non-Fuzzy Merge Notice
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = cs.primaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.35f))
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Filled.Shield, contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Accuracy Rule: Duplicates are matched strictly by exact normalized website domain, exact email, or exact 10-digit phone. Businesses are never merged based only on similar names.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurface
                    )
                }
            }
        }

        // Quality Score Overview
        item {
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Dataset Quality Score", style = MaterialTheme.typography.titleMedium)
                        Text("${s.totalRecords} total business record(s)", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    Text(
                        text = "${s.avgQualityScore}/100",
                        style = MaterialTheme.typography.headlineMedium.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.Bold),
                        color = when {
                            s.avgQualityScore >= 70 -> sem.success
                            s.avgQualityScore >= 40 -> sem.warning
                            else -> cs.onSurfaceVariant
                        }
                    )
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { (s.avgQualityScore / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = when {
                        s.avgQualityScore >= 70 -> sem.success
                        s.avgQualityScore >= 40 -> sem.warning
                        else -> cs.error
                    },
                    trackColor = cs.surfaceContainerHighest
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    StatusPill("High (70+): ${s.highQualityCount}", sem.success, sem.successContainer)
                    StatusPill("Med (40-69): ${s.mediumQualityCount}", sem.warning, sem.warningContainer)
                    StatusPill("Low (<40): ${s.lowQualityCount}", cs.error, cs.errorContainer)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onNormalizeAll,
                        enabled = !isCleaning && s.totalRecords > 0,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("normalize_records_btn")
                    ) {
                        if (isCleaning) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                        } else {
                            Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Normalize & Rescore")
                    }
                    OutlinedButton(
                        onClick = onRemoveDuplicates,
                        enabled = !isCleaning && report.duplicateGroups.isNotEmpty(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("remove_duplicates_btn"),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error)
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Dedupe (${report.duplicateGroups.size})")
                    }
                }
            }
        }

        // Missing & Invalid Field Audit
        item {
            SectionCard {
                Text("Missing & Invalid Field Audit", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                AuditRow("Missing Business Name", s.missingName, s.totalRecords)
                AuditRow("Missing Official Email", s.missingEmail, s.totalRecords)
                AuditRow("Missing Phone Number", s.missingPhone, s.totalRecords)
                AuditRow("Missing Address", s.missingAddress, s.totalRecords)
                AuditRow("Missing Industry / Category", s.missingIndustry, s.totalRecords)
                AuditRow("Invalid Emails Flagged", s.invalidEmails, s.totalRecords)
                AuditRow("Duplicate Email Occurrences", s.duplicateEmailCount, s.totalRecords)
            }
        }

        // Strict Duplicate Groups
        item {
            SectionHeader(
                title = "Exact Duplicate Groups (${report.duplicateGroups.size})",
                subtitle = "Deduplication keeps the highest quality score record in each group"
            )
        }
        if (report.duplicateGroups.isEmpty()) {
            item {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = sem.success, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("No exact duplicates detected", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "All stored records have unique normalized domains, emails, and phones.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        } else {
            items(report.duplicateGroups) { g ->
                SectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(g.matchType.replace("_", " "), sem.warning, sem.warningContainer)
                        Text(
                            "${g.recordIds.size} records",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = g.matchKey,
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily)
                    )
                    Spacer(Modifier.height(4.dp))
                    g.sourceUrls.forEachIndexed { i, url ->
                        val bName = g.businessNames.getOrNull(i) ?: "N/A"
                        Text(
                            text = "• $bName — $url",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun AuditRow(label: String, count: Int, total: Int) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalSemanticColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (count > 0) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = sem.warning, modifier = Modifier.size(14.dp))
            }
            Text(
                text = if (total > 0) "$count / $total" else "0",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                color = if (count > 0) sem.warning else sem.success
            )
        }
    }
}
